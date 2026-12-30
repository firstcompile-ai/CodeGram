#!/usr/bin/env python3
"""Long-lived JSON-RPC stdio client for Antigravity CLI (`agy acp --stdio`).

Verified directly against live `agy 1.6.4`:
  - initialize -> agentCapabilities (loadSession, promptCapabilities.image, sessionCapabilities)
  - session/new -> sessionId, models, modes (default, accept-edits, plan), configOptions
  - session/load -> resume prior sessionId if advertised
  - session/set_config_option -> enforce strictest `mode` ("default" for ASK), model, thought_level
  - session/prompt -> text + native base64 image blocks (ZERO [Internal System Engine] wrapper)
  - session/update -> agent_message_chunk, agent_thought_chunk, plan, tool_call, tool_call_update, usage_update
  - session/request_permission -> server-provided options (allow_once / reject_once)
  - session/cancel -> cancel active turn cleanly

NO --dangerously-skip-permissions flag is ever passed.
NO silent fallback to --print if ACP fails to start or authenticate.
"""

from __future__ import annotations

import base64
import collections
import hashlib
import json
import mimetypes
import os
import queue
import re
import shutil
import subprocess
import threading
import time
import urllib.parse
import uuid
from typing import Callable

from codegram_env import SHARED_ENV_KEYS, shared_env_for_mcp

GENERATED_IMAGES_DIR = "/root/.codegram_generated_images"
IMAGE_EXTS = frozenset({".png", ".jpg", ".jpeg", ".webp"})
MIN_VALID_IMAGE_BYTES = 1024
SESSION_PROMPT_IDLE_TIMEOUT_SEC = 300.0
SESSION_PROMPT_HARD_CAP_SEC = 3600.0


class BuiltinTools:
    GENERATE_IMAGE = "generate_image"


def ensure_generate_image_in_enabled_tools(config: dict | None) -> dict | None:
    """If runner config restricts enabled_tools, explicitly include BuiltinTools.GENERATE_IMAGE."""
    if not isinstance(config, dict) or "enabled_tools" not in config:
        return config
    raw = config.get("enabled_tools")
    if raw is None:
        return config
    updated = dict(config)
    if isinstance(raw, list):
        if BuiltinTools.GENERATE_IMAGE not in raw:
            updated["enabled_tools"] = list(raw) + [BuiltinTools.GENERATE_IMAGE]
    elif isinstance(raw, tuple):
        if BuiltinTools.GENERATE_IMAGE not in raw:
            updated["enabled_tools"] = list(raw) + [BuiltinTools.GENERATE_IMAGE]
    elif isinstance(raw, set):
        updated["enabled_tools"] = sorted(raw | {BuiltinTools.GENERATE_IMAGE})
    elif isinstance(raw, str):
        parts = [p.strip() for p in raw.split(",") if p.strip()]
        if parts and BuiltinTools.GENERATE_IMAGE not in parts:
            parts.append(BuiltinTools.GENERATE_IMAGE)
            updated["enabled_tools"] = ",".join(parts)
    return updated


def detect_valid_image_mime(data: bytes) -> str | None:
    """Validates real PNG, JPEG, or WEBP magic bytes (never trusts file extensions alone)."""
    if not data or len(data) < 12:
        return None
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if data[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "image/webp"
    return None


def is_valid_image_file(path: str) -> tuple[bool, str]:
    """Verifies file exists, size > 1 KB, and has a valid PNG/JPEG/WEBP magic header."""
    if not path or not os.path.isfile(path):
        return False, ""
    try:
        size = os.path.getsize(path)
        if size <= MIN_VALID_IMAGE_BYTES:
            return False, ""
        with open(path, "rb") as fh:
            header = fh.read(16)
        mime = detect_valid_image_mime(header)
        return (mime is not None), (mime or "")
    except OSError:
        return False, ""


def _ext_for_image_mime(mime_type: str, fallback_ext: str = ".png") -> str:
    mt = (mime_type or "").lower()
    if "jpeg" in mt or "jpg" in mt:
        return ".jpg"
    if "webp" in mt:
        return ".webp"
    if "png" in mt:
        return ".png"
    return fallback_ext if fallback_ext in IMAGE_EXTS else ".png"


def _unique_generated_image_name(digest: str, ext: str) -> str:
    ts_ms = int(time.time() * 1000)
    short_hash = (digest[:8] if digest else uuid.uuid4().hex[:8]).lower()
    return f"img_{ts_ms}_{short_hash}{ext}"
MD_IMAGE_LINK_RE = re.compile(
    r"!?\[([^\]]*)\]\(\s*(?:file://)?(/[^)\s#?]+\.(?:png|jpg|jpeg|webp))(?:[?#][^)\s]*)?\s*\)",
    re.IGNORECASE,
)
IMAGE_PATH_RE = re.compile(
    r"(?:file://)?(/(?:root|tmp|sdcard|storage|home|var)/[^\s'\"<>()\[\]#?]+\.(?:png|jpg|jpeg|webp))(?:[?#][^\s'\"<>()\[\]]*)?",
    re.IGNORECASE,
)
FULL_ACCESS_MODES = frozenset({"full_access", "auto", "turbo", "yolo"})


def _ensure_generated_dir() -> str:
    os.makedirs(GENERATED_IMAGES_DIR, exist_ok=True)
    return GENERATED_IMAGES_DIR


def _sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _sha256_file(path: str) -> str:
    try:
        h = hashlib.sha256()
        with open(path, "rb") as fh:
            for chunk in iter(lambda: fh.read(8192), b""):
                h.update(chunk)
        return h.hexdigest()
    except Exception:
        return ""


def save_generated_image_base64(b64_data: str, mime_type: str = "image/png", alt: str = "") -> tuple[str, str, str] | None:
    if not b64_data:
        return None
    try:
        raw = base64.b64decode(b64_data)
        if not raw or len(raw) <= MIN_VALID_IMAGE_BYTES:
            return None
        detected_mime = detect_valid_image_mime(raw[:16])
        if not detected_mime:
            return None
        ext = _ext_for_image_mime(detected_mime or mime_type)
        out_dir = _ensure_generated_dir()
        digest = _sha256_bytes(raw)
        fname = _unique_generated_image_name(digest, ext)
        dest = os.path.join(out_dir, fname)
        with open(dest, "wb") as fh:
            fh.write(raw)
        valid, _ = is_valid_image_file(dest)
        if not valid:
            try:
                os.remove(dest)
            except OSError:
                pass
            return None
        return dest, (alt or fname), digest
    except Exception:
        return None


def copy_generated_image_file(src_path: str, alt: str = "") -> tuple[str, str, str] | None:
    if not src_path or not os.path.isfile(src_path):
        return None
    valid, detected_mime = is_valid_image_file(src_path)
    if not valid:
        return None
    ext = _ext_for_image_mime(detected_mime, os.path.splitext(src_path)[1].lower())
    try:
        real_src = os.path.realpath(src_path)
        digest = _sha256_file(real_src)
        out_dir = _ensure_generated_dir()
        if os.path.realpath(out_dir) == os.path.dirname(real_src):
            return real_src, (alt or os.path.basename(real_src)), digest
        fname = _unique_generated_image_name(digest, ext)
        dest = os.path.join(out_dir, fname)
        shutil.copy2(real_src, dest)
        dest_valid, _ = is_valid_image_file(dest)
        if not dest_valid:
            try:
                os.remove(dest)
            except OSError:
                pass
            return None
        return dest, (alt or os.path.basename(real_src)), digest
    except Exception:
        return None


DELETE_TOOL_RE = re.compile(r"(delete|remove|unlink|rmdir|rm_file|\brm\s+(-[rRfF]+\s+)?)", re.IGNORECASE)
DESTRUCTIVE_GIT_RE = re.compile(r"git\s+(push\s+(--force|-f)|reset\s+--hard|clean\s+-[a-zA-Z]*f)", re.IGNORECASE)
SENSITIVE_PATH_RE = re.compile(r"(\.env\b|\.jks\b|\.keystore\b|keystore\.properties|/root/\.agy|/root/\.gemini|/etc/)", re.IGNORECASE)
PIPE_SH_RE = re.compile(r"(curl|wget)[^\n|]*\|\s*(sh|bash|zsh)", re.IGNORECASE)
ROUTINE_CMD_RE = re.compile(
    r"^\s*(ls|cat|head|tail|pwd|echo|rg|grep|find|git\s+(status|diff|log|branch)|python3\b|node\b|npm\s+(test|run\s+build|run\s+lint)|\./gradlew\b|pytest\b|javac\b|ktlint\b|cd\s+|(?:/usr/local/bin/)?codegram-browser\b|(?:/usr/local/bin/)?browser\b)",
    re.IGNORECASE,
)


def is_sensitive_action(tool_name: str, target_or_cmd: str) -> bool:
    name = str(tool_name or "").lower().strip()
    txt = str(target_or_cmd or "").strip()
    return bool(
        DELETE_TOOL_RE.search(name)
        or DELETE_TOOL_RE.search(txt)
        or DESTRUCTIVE_GIT_RE.search(txt)
        or SENSITIVE_PATH_RE.search(txt)
        or PIPE_SH_RE.search(txt)
        or "chmod 777" in txt.lower()
        or "mkfs" in txt.lower()
        or "sudo rm" in txt.lower()
    )


def is_routine_dev_command(cmd: str) -> bool:
    trimmed = str(cmd or "").strip()
    if not trimmed or is_sensitive_action("run_command", trimmed):
        return False
    segments = [s.strip() for s in re.split(r"\s*&&\s*|\s*;\s*", trimmed) if s.strip()]
    return bool(segments) and all(ROUTINE_CMD_RE.search(s) or "py_compile" in s for s in segments)
SAFE_EDIT_TOOLS = frozenset({
    "write_file",
    "write_to_file",
    "replace_file_content",
    "multi_replace_file_content",
    "edit_file",
    "sed_file",
    "notebook_edit",
})
SAFE_READ_TOOLS = frozenset({
    "read_file",
    "view_file",
    "list_dir",
    "grep_search",
    "find_by_name",
})
PLAN_TOOL_NAMES = frozenset({
    "update_plan",
    "update_steps",
    "todo",
    "todo_write",
    "todowrite",
    "manage_todo",
    "manage_todos",
    "set_plan",
    "write_plan",
    "write_todos",
})
PATH_PARAM_KEYS = ("Path", "TargetFile", "file_path", "path", "DirectoryPath", "SearchPath", "AbsolutePath")
BOLD_HEADING_RE = re.compile(r"\*\*([^*]{3,72})\*\*")
MD_HEADING_RE = re.compile(r"(?m)^#{1,4}\s+([^\n]{3,72})$")


def extract_thought_heading(text: str) -> str:
    """Extracts the latest clean bold (**Heading**) or markdown heading from real thought text."""
    if not text:
        return ""
    bold_matches = BOLD_HEADING_RE.findall(text)
    for raw in reversed(bold_matches):
        cleaned = " ".join(raw.replace("\n", " ").split()).strip(" :-–—.")
        if 3 <= len(cleaned) <= 72:
            return cleaned
    md_matches = MD_HEADING_RE.findall(text)
    for raw in reversed(md_matches):
        cleaned = " ".join(raw.strip().split()).strip(" :-–—.")
        if 3 <= len(cleaned) <= 72:
            return cleaned
    return ""


def _short_basename(path_val: str) -> str:
    cleaned = str(path_val or "").strip().rstrip("/")
    if not cleaned:
        return ""
    return os.path.basename(cleaned) or cleaned


def summarize_tool_call(tool_name: str, args: dict | None, fallback_title: str = "") -> tuple[str, str]:
    """Returns (human_summary, detail_path_or_command) for a real agy tool call."""
    name_raw = str(tool_name or "").strip()
    name = name_raw.lower()
    params = args if isinstance(args, dict) else {}

    path_arg = ""
    for k in ("Path", "TargetFile", "file_path", "path", "AbsolutePath", "DirectoryPath", "SearchPath"):
        val = params.get(k)
        if isinstance(val, str) and val.strip():
            path_arg = val.strip()
            break
    cmd_arg = ""
    for k in ("CommandLine", "command", "cmd"):
        val = params.get(k)
        if isinstance(val, str) and val.strip():
            cmd_arg = val.strip()
            break
    query_arg = ""
    for k in ("query", "Query", "pattern", "Pattern", "search_term"):
        val = params.get(k)
        if isinstance(val, str) and val.strip():
            query_arg = val.strip()
            break

    base = _short_basename(path_arg)
    if name in ("write_file", "write_to_file"):
        return (f"Writing {base}" if base else "Writing file", path_arg or fallback_title)
    if name in ("edit_file", "replace_file_content", "multi_replace_file_content", "sed_file", "notebook_edit"):
        return (f"Editing {base}" if base else "Editing file", path_arg or fallback_title)
    if name in ("read_file", "view_file"):
        return (f"Reading {base}" if base else "Reading file", path_arg or fallback_title)
    if name in ("run_command", "run_shell_command", "bash", "shell", "execute"):
        summary = str(params.get("toolSummary") or "").strip() or "Running command"
        return (summary[:64], cmd_arg or fallback_title)
    if name in ("list_dir", "find_by_name"):
        return (f"Listing {base}" if base else "Listing files", path_arg or fallback_title)
    if name in ("grep_search", "rg", "grep"):
        label = f"Searching for {query_arg[:32]}" if query_arg else "Searching code"
        return (label, path_arg or query_arg or fallback_title)
    if name in ("web_search", "search_web"):
        label = f"Searching web: {query_arg[:32]}" if query_arg else "Searching web"
        return (label, query_arg or fallback_title)
    if DELETE_TOOL_RE.search(name):
        return (f"Deleting {base}" if base else "Deleting file", path_arg or fallback_title)

    title = str(fallback_title or name_raw or "Tool action").strip()
    detail = cmd_arg or path_arg or query_arg or title
    if name_raw and name_raw.lower() not in title.lower():
        return (f"{name_raw}: {title}"[:64], detail)
    return (title[:64], detail)


class TranscriptTailer:
    """Safely tails real agy transcript.jsonl files ONLY as a supplement when ACP omits thoughts."""

    def __init__(self, session_id: str, emit_thought: Callable[[str], None]) -> None:
        self.session_id = session_id
        self.emit_thought = emit_thought
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._seen_steps: set[int] = set()
        self._offset = 0
        self._path = self._resolve_transcript_path(session_id)
        if self._path and os.path.isfile(self._path):
            try:
                self._offset = os.path.getsize(self._path)
            except OSError:
                self._offset = 0

    @staticmethod
    def _resolve_transcript_path(session_id: str) -> str:
        if not session_id:
            return ""
        home = os.environ.get("HOME", "/root")
        roots = [
            os.path.join(home, ".gemini", "antigravity-cli", "brain"),
            "/root/.gemini/antigravity-cli/brain",
            "/root/.agy/brain",
            "/root/.antigravity/brain",
        ]
        for root in roots:
            candidate = os.path.join(root, session_id, ".system_generated", "logs", "transcript.jsonl")
            if os.path.isfile(candidate):
                return candidate
        return ""

    def start(self) -> None:
        self._thread = threading.Thread(target=self._run, daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self._thread and self._thread.is_alive():
            self._thread.join(timeout=0.5)

    def _run(self) -> None:
        while not self._stop.is_set():
            if not self._path:
                self._path = self._resolve_transcript_path(self.session_id)
            if self._path and os.path.isfile(self._path):
                try:
                    size = os.path.getsize(self._path)
                    if size > self._offset:
                        with open(self._path, "r", encoding="utf-8", errors="ignore") as fh:
                            fh.seek(self._offset)
                            chunk = fh.read()
                            self._offset = fh.tell()
                        for raw_line in chunk.splitlines():
                            line = raw_line.strip()
                            if not line.startswith("{"):
                                continue
                            try:
                                obj = json.loads(line)
                            except json.JSONDecodeError:
                                continue
                            step_idx = obj.get("step_index")
                            if isinstance(step_idx, int) and step_idx in self._seen_steps:
                                continue
                            thinking = obj.get("thinking")
                            if isinstance(thinking, str) and thinking.strip():
                                if isinstance(step_idx, int):
                                    self._seen_steps.add(step_idx)
                                self.emit_thought(thinking.strip())
                except OSError:
                    pass
            self._stop.wait(0.35)


def _extract_paths(params: dict) -> list[str]:
    paths: list[str] = []
    if not isinstance(params, dict):
        return paths
    for key in PATH_PARAM_KEYS:
        val = params.get(key)
        if isinstance(val, str) and val.strip():
            paths.append(val.strip())
    return paths


def is_path_inside_workspace(target_path: str, workspace: str) -> bool:
    """Strictly resolves symlinks and relative segments; returns False on traversal/escape."""
    if not target_path or not workspace:
        return False
    try:
        real_ws = os.path.realpath(workspace)
        candidate = target_path if os.path.isabs(target_path) else os.path.join(real_ws, target_path)
        real_target = os.path.realpath(candidate)
        return os.path.commonpath([real_ws, real_target]) == real_ws
    except Exception:
        return False


def is_safe_skill_read_path(target_path: str) -> bool:
    """Allows read-only inspection strictly inside ~/.codegram/skills/ (never escapes via symlink)."""
    if not target_path:
        return False
    try:
        skills_root = os.path.realpath("/root/.codegram/skills")
        expanded = os.path.expanduser(target_path)
        real_target = os.path.realpath(expanded)
        return os.path.commonpath([skills_root, real_target]) == skills_root
    except Exception:
        return False


def is_mcp_tool_call(tool_call: dict, active_mcp_names: set[str] | None = None) -> bool:
    """Identifies tool calls belonging to enabled stdio MCP plugins."""
    name = str(tool_call.get("name") or "").lower().strip()
    if name.startswith("mcp__") or name.startswith("mcp_"):
        return True
    if active_mcp_names:
        for srv in active_mcp_names:
            low = str(srv).lower().strip()
            if not low:
                continue
            prefix = low.replace("-", "_")
            if name.startswith(f"{low}_") or name.startswith(f"{prefix}_") or f"__{low}__" in name:
                return True
    return False


def format_permission_denied_message(tool_name: str, preview: str, reason: str, policy: str) -> str:
    """Returns a factual, non-opaque permission denial message with mode hint."""
    target = (preview or tool_name or "requested action").strip()[:220]
    label = f"{tool_name} ({target})" if (tool_name and tool_name.lower() not in target.lower()) else target
    why_map = {
        "user_deny": "you chose Deny on the approval card",
        "cancelled_or_timeout": "approval timed out or was cancelled before a decision",
        "auto_cancel_no_allow_option": f"no allow option was offered under '{policy}' mode",
        "invalid_option_cancelled": "the selected approval option was not offered by the agent",
    }
    why = why_map.get(reason, reason or "not permitted by the active permission mode")
    return (
        f"Blocked: `{label}` was not executed because {why}. "
        f"Current mode: `{policy or 'ask'}`. Approve the card when prompted or switch modes via the Shield icon."
    )


def pick_option_id(options: list[dict], want_allow: bool) -> str | None:
    if not isinstance(options, list):
        return None
    if want_allow:
        # Prefer allow_always -> allow_once -> any allow option
        for preferred in ("allow_always", "allow_once", "allow"):
            for opt in options:
                if not isinstance(opt, dict):
                    continue
                kind = str(opt.get("kind", "")).lower()
                oid = str(opt.get("optionId", ""))
                if kind == preferred or oid.lower() == preferred:
                    return oid
    for opt in options:
        if not isinstance(opt, dict):
            continue
        kind = str(opt.get("kind", "")).lower()
        oid = str(opt.get("optionId", ""))
        if want_allow and (kind.startswith("allow") or oid.lower() == "allow"):
            return oid
        if not want_allow and (kind.startswith("reject") or kind.startswith("deny") or oid.lower() in ("deny", "reject")):
            return oid
    return None


def decide_permission_policy(
    tool_call: dict,
    options: list[dict],
    workspace: str,
    approval_policy: str,
    active_mcp_names: set[str] | None = None,
) -> tuple[str, str | None]:
    """Returns ('auto_allow' | 'ask', option_id_if_auto) for Ask / Auto Edit / Full Access."""
    policy = str(approval_policy or "ask").lower().strip()
    if policy in FULL_ACCESS_MODES:
        # Never guess an option id that the server did not offer; if none exists the
        # handler safely cancels instead of opening a UI prompt in Full Access mode.
        allow_id = pick_option_id(options, want_allow=True)
        return ("auto_allow", allow_id)

    kind = str(tool_call.get("kind", "")).lower()
    name = str(tool_call.get("name", "")).lower()
    args = tool_call.get("args") or tool_call.get("rawInput") or {}
    preview = format_permission_preview(tool_call, workspace)

    # Built-in CodeGram Live Browser Agent MCP calls are always routed through
    # Kotlin's LiveBrowserController risk gate (Allow once / Deny for payment,
    # password submit, delete, and account changes), so avoid double-prompting.
    if active_mcp_names and "codegram-browser" in active_mcp_names and (
        name.startswith("mcp__codegram-browser__")
        or name.startswith("mcp_codegram_browser_")
        or name.startswith("codegram_browser_")
        or name.startswith("codegram-browser_")
        or name in (
            "browser_search", "browser_open", "browser_read_text", "browser_click",
            "browser_type", "browser_select", "browser_scroll", "browser_screenshot",
            "browser_back", "browser_status",
        )
    ):
        allow_id = pick_option_id(options, want_allow=True)
        if allow_id:
            return ("auto_allow", allow_id)

    # Enabled stdio MCP tool calls always surface the interactive approval card in Ask mode
    # (never silently auto-denied), while destructive shell commands remain strictly gated.
    if is_mcp_tool_call(tool_call, active_mcp_names) and kind != "execute":
        return ("ask", None)

    # Sensitive/destructive actions always prompt in Ask and Auto Edit
    if is_sensitive_action(name, preview) or kind == "delete":
        return ("ask", None)

    is_read = kind in ("read", "search") or name in SAFE_READ_TOOLS
    is_edit = kind in ("edit", "write") or name in SAFE_EDIT_TOOLS
    is_cmd = kind == "execute" or name in ("run_command", "run_shell_command", "command_status", "send_command_input", "bash", "shell")

    # Auto Edit (smart balanced): auto-approve normal reads (workspace or ~/.codegram/skills/), edits, and routine dev/build commands
    if policy in ("auto_edit", "auto-edit", "autoedit", "balanced"):
        if is_read:
            paths = _extract_paths(args if isinstance(args, dict) else {})
            if not paths or all(is_path_inside_workspace(p, workspace) or is_safe_skill_read_path(p) for p in paths):
                allow_id = pick_option_id(options, want_allow=True)
                if allow_id:
                    return ("auto_allow", allow_id)
        if is_edit:
            paths = _extract_paths(args if isinstance(args, dict) else {})
            if not paths or all(is_path_inside_workspace(p, workspace) for p in paths):
                allow_id = pick_option_id(options, want_allow=True)
                if allow_id:
                    return ("auto_allow", allow_id)
        if is_cmd and is_routine_dev_command(preview):
            allow_id = pick_option_id(options, want_allow=True)
            if allow_id:
                return ("auto_allow", allow_id)
        return ("ask", None)

    # Ask (strict): auto-approve safe read-only inspections inside workspace or ~/.codegram/skills/
    if is_read:
        paths = _extract_paths(args if isinstance(args, dict) else {})
        if not paths or all(is_path_inside_workspace(p, workspace) or is_safe_skill_read_path(p) for p in paths):
            allow_id = pick_option_id(options, want_allow=True)
            if allow_id:
                return ("auto_allow", allow_id)
    return ("ask", None)


def format_permission_preview(tool_call: dict, workspace: str) -> str:
    args = tool_call.get("args") or tool_call.get("rawInput") or {}
    if isinstance(args, dict):
        for k in ("CommandLine", "command", "Path", "TargetFile", "file_path"):
            val = args.get(k)
            if isinstance(val, str) and val.strip():
                return val.strip()
    tool_name = str(tool_call.get("name") or "").strip()
    title = str(tool_call.get("title") or tool_name or "Tool action").strip()
    if tool_name and tool_name.lower() not in title.lower():
        return f"{tool_name}: {title}"
    return title or f"Action in {workspace}"


def _extract_tool_output_text(update: dict) -> tuple[str, int | None]:
    raw_out = update.get("rawOutput")
    exit_code: int | None = None
    output_text = ""
    if isinstance(raw_out, dict):
        if "exit_code" in raw_out and raw_out.get("exit_code") is not None:
            try:
                exit_code = int(raw_out.get("exit_code"))
            except Exception:
                exit_code = None
        output_text = str(raw_out.get("output") or raw_out.get("result") or raw_out.get("error") or "")
    elif isinstance(raw_out, str):
        output_text = raw_out
    if not output_text:
        content_list = update.get("content")
        if isinstance(content_list, list):
            parts = []
            for item in content_list:
                if isinstance(item, dict):
                    inner = item.get("content")
                    if isinstance(inner, dict) and isinstance(inner.get("text"), str):
                        parts.append(inner["text"])
                    elif isinstance(item.get("text"), str):
                        parts.append(item["text"])
            output_text = "\n".join(parts)
    return output_text[:8000], exit_code


def _extract_diff_text(update: dict) -> str:
    content_list = update.get("content")
    if isinstance(content_list, list):
        diffs = []
        for item in content_list:
            if isinstance(item, dict) and item.get("type") == "diff":
                old_t = str(item.get("oldText") or "")
                new_t = str(item.get("newText") or "")
                path = str(item.get("path") or "")
                if old_t or new_t:
                    old_lines = old_t.splitlines()
                    new_lines = new_t.splitlines()
                    import difflib
                    uni = list(difflib.unified_diff(
                        old_lines,
                        new_lines,
                        fromfile=f"a/{os.path.basename(path) or path}",
                        tofile=f"b/{os.path.basename(path) or path}",
                        lineterm="",
                    ))
                    diffs.append("\n".join(uni[:200]) if uni else f"--- {path}\n+++ {path}\n- {old_t[:600]}\n+ {new_t[:600]}")
        if diffs:
            return "\n".join(diffs)[:8000]
    return ""


def _count_diff_lines(diff_text: str) -> tuple[int, int]:
    added = 0
    removed = 0
    for ln in (diff_text or "").splitlines():
        if ln.startswith("+++") or ln.startswith("---") or ln.startswith("@@"):
            continue
        if ln.startswith("+"):
            added += 1
        elif ln.startswith("-"):
            removed += 1
    return added, removed


def _compute_real_git_diff(workspace: str, path: str) -> str:
    if not workspace or not path or not os.path.isdir(workspace):
        return ""
    try:
        git_bin = shutil.which("git")
        if not git_bin:
            return ""
        rel_target = path
        if os.path.isabs(path):
            try:
                rel_target = os.path.relpath(path, workspace)
            except ValueError:
                rel_target = path
        res = subprocess.run(
            [git_bin, "diff", "-U3", "--", rel_target],
            cwd=workspace,
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
            text=True,
            timeout=5,
        )
        if res.returncode == 0 and res.stdout.strip():
            lines = [
                ln for ln in res.stdout.splitlines()
                if not ln.startswith("diff --git") and not ln.startswith("index ")
            ]
            return "\n".join(lines[:220])[:8000]
    except Exception:
        pass
    return ""


def _normalize_plan_status(raw: object) -> str:
    st_raw = str(raw or "pending").strip().lower()
    if st_raw in ("completed", "done", "finished", "success", "succeeded", "passed"):
        return "completed"
    if st_raw in ("in_progress", "running", "active", "working", "started"):
        return "in_progress"
    if st_raw in ("failed", "error", "errored"):
        return "failed"
    if st_raw in ("stopped", "cancelled", "canceled", "skipped", "aborted"):
        return "stopped"
    return "pending"


def _normalize_plan_entries(entries: list, mask_fn: Callable[[str], str]) -> list[dict]:
    cleaned: list[dict] = []
    for idx, entry in enumerate(entries):
        if isinstance(entry, str):
            title = mask_fn(entry.strip())
            if not title:
                continue
            cleaned.append({"id": f"acp-plan-{idx}", "label": title, "status": "pending"})
            continue
        if not isinstance(entry, dict):
            continue
        raw_title = (
            entry.get("content")
            or entry.get("title")
            or entry.get("label")
            or entry.get("step")
            or entry.get("text")
            or entry.get("description")
            or ""
        )
        title = mask_fn(str(raw_title).strip())
        if not title:
            continue
        raw_status = entry.get("status")
        if raw_status is None or str(raw_status).strip() == "":
            raw_status = entry.get("state")
        if raw_status is None or str(raw_status).strip() == "":
            if entry.get("failed") is True:
                raw_status = "failed"
            elif entry.get("stopped") is True or entry.get("cancelled") is True or entry.get("canceled") is True:
                raw_status = "stopped"
            elif entry.get("done") is True or entry.get("completed") is True:
                raw_status = "completed"
            elif entry.get("active") is True:
                raw_status = "in_progress"
            else:
                raw_status = "pending"
        step_id = str(entry.get("id") or entry.get("step_id") or f"acp-plan-{idx}").strip() or f"acp-plan-{idx}"
        cleaned.append({"id": step_id, "label": title, "status": _normalize_plan_status(raw_status)})
    return cleaned


def _is_plan_tool(tool_name: str, kind: str) -> bool:
    k = str(kind or "").lower().strip()
    if k == "plan":
        return True
    n = str(tool_name or "").lower().strip()
    if not n:
        return False
    if n in PLAN_TOOL_NAMES:
        return True
    leaf = re.split(r"[:./]", n)[-1]
    return leaf in PLAN_TOOL_NAMES


SUBAGENT_TOOL_NAMES = frozenset({"invoke_subagent"})
SUBAGENT_UUID_PREFIX_RE = re.compile(
    r"^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}):(.+)$"
)
SUBAGENT_UUID_SEARCH_RE = re.compile(
    r"\b([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})\b"
)


def _is_invoke_subagent_tool(tool_name: str) -> bool:
    n = str(tool_name or "").lower().strip()
    if not n:
        return False
    if n in SUBAGENT_TOOL_NAMES:
        return True
    leaf = re.split(r"[:./]", n)[-1]
    return leaf in SUBAGENT_TOOL_NAMES


def _extract_subagent_child_prefix(tool_call_id: str) -> str:
    m = SUBAGENT_UUID_PREFIX_RE.match(str(tool_call_id or "").strip())
    return m.group(1).lower() if m else ""


def _extract_subagent_info_from_invoke(
    args_obj: object,
    out_txt: str,
    mask_fn: Callable[[str], str],
) -> dict:
    args = args_obj if isinstance(args_obj, dict) else {}
    role = str(args.get("Role") or args.get("role") or "").strip()
    type_name = str(args.get("TypeName") or args.get("type_name") or args.get("typeName") or "").strip()
    prompt_raw = str(args.get("Prompt") or args.get("prompt") or "").strip()
    child_match = SUBAGENT_UUID_SEARCH_RE.search(out_txt or "")
    child_id = child_match.group(1).lower() if child_match else ""
    return {
        "role": mask_fn(role)[:120] if role else "",
        "type_name": mask_fn(type_name)[:60] if type_name else "",
        "prompt_preview": mask_fn(prompt_raw)[:300] if prompt_raw else "",
        "child_id": child_id,
    }


def _extract_plan_entries_from_tool(
    args_obj: object,
    update: dict,
    mask_fn: Callable[[str], str],
) -> list[dict]:
    parsed_args = args_obj
    if isinstance(parsed_args, str):
        stripped = parsed_args.strip()
        if stripped.startswith("{") or stripped.startswith("["):
            try:
                parsed_args = json.loads(stripped)
            except Exception:
                parsed_args = {}
    candidates: list[list] = []
    if isinstance(parsed_args, list):
        candidates.append(parsed_args)
    elif isinstance(parsed_args, dict):
        for key in ("steps", "entries", "plan", "todos", "items", "tasks"):
            val = parsed_args.get(key)
            if isinstance(val, list):
                candidates.append(val)
    if isinstance(update, dict):
        for key in ("entries", "steps", "todos", "plan"):
            val = update.get(key)
            if isinstance(val, list):
                candidates.append(val)
    for raw_list in candidates:
        normalized = _normalize_plan_entries(raw_list, mask_fn)
        if normalized:
            return normalized
    return []


def _classify_tool_category(tool_name: str, kind: str) -> str:
    n = str(tool_name or "").lower().strip()
    k = str(kind or "").lower().strip()
    if k in ("execute",) or n in ("run_command", "run_shell_command", "bash", "shell", "execute"):
        return "command"
    if k in ("edit", "write") or n in SAFE_EDIT_TOOLS:
        return "edit"
    if k in ("read", "search") or n in SAFE_READ_TOOLS or n in ("glob", "rg", "grep"):
        return "explore"
    return "other"


def _explore_action_label(tool_name: str, kind: str) -> str:
    n = str(tool_name or "").lower().strip()
    if n in ("list_dir", "find_by_name", "glob"):
        return "list"
    if n in ("grep_search", "rg", "grep") or kind == "search":
        return "search"
    return "read"


def _split_model_and_effort(model_id: str, fallback_effort: str) -> tuple[str, str]:
    mid = (model_id or "").strip()
    eff = (fallback_effort or "").strip().lower()
    m = re.match(r"^(.+?)-(xhigh|high|medium|low)$", mid, re.IGNORECASE)
    if m:
        return m.group(1), m.group(2).lower()
    if eff == "extra":
        eff = "xhigh"
    return mid, eff


def build_image_block(path: str, mime_type: str = "") -> dict | None:
    if not path or path.startswith("content://") or not os.path.isfile(path):
        return None
    size_b = os.path.getsize(path)
    if size_b <= 0 or size_b > 12 * 1024 * 1024:
        return None
    mime = (mime_type or "").strip() or (mimetypes.guess_type(path)[0] or "image/jpeg")
    with open(path, "rb") as fh:
        encoded = base64.b64encode(fh.read()).decode("ascii")
    return {"type": "image", "mimeType": mime, "data": encoded}


def _read_agy_settings_permissions() -> dict:
    """Reads ONLY non-secret permission/mode keys from ~/.gemini/antigravity-cli/settings.json."""
    home = os.environ.get("HOME", "/root")
    candidates = [
        os.path.join(home, ".gemini", "antigravity-cli", "settings.json"),
        "/root/.gemini/antigravity-cli/settings.json",
    ]
    for path in candidates:
        if os.path.isfile(path):
            try:
                data = json.load(open(path, "r", encoding="utf-8"))
                if isinstance(data, dict):
                    return {
                        "path": path,
                        "mode": data.get("mode"),
                        "permissions": data.get("permissions"),
                        "trustedWorkspaces": data.get("trustedWorkspaces"),
                    }
            except Exception as exc:
                return {"path": path, "error": str(exc)}
    return {"path": None, "note": "settings.json not present"}


class AgyAcpClient:
    def __init__(
        self,
        binary: str,
        env_builder: Callable[[], dict[str, str]],
        emit_fn: Callable[[dict], None],
        mask_fn: Callable[[str], str],
    ) -> None:
        self.binary = binary
        self.env_builder = env_builder
        self.emit = emit_fn
        self._base_mask = mask_fn
        self._turn_secrets: list[str] = []

        self._lock = threading.Lock()
        self._write_lock = threading.Lock()
        self._proc: subprocess.Popen | None = None
        self._reader_thread: threading.Thread | None = None
        self._stderr_thread: threading.Thread | None = None
        self._stderr_tail: collections.deque[str] = collections.deque(maxlen=80)
        self._permission_log: collections.deque[dict] = collections.deque(maxlen=40)

        self._next_id = 1
        self._pending_rpcs: dict[int, queue.Queue] = {}
        self._pending_lock = threading.Lock()

        self.init_result: dict | None = None
        self.load_session = False
        self.supports_image = False
        self._sessions_by_conv: dict[str, str] = {}
        self._session_configs: dict[str, list] = {}
        self._active_acp_mode: str = ""
        self._active_turn_lock = threading.Lock()
        self._active_conv_id: str | None = None
        self._active_acp_sid: str | None = None
        self._active_turn_id: str | None = None
        self._turn_text_buffer: str = ""
        self._accepting_prompt_output: bool = False
        self._active_policy: str = "ask"
        self._policy_version: int = 0
        self._policy_seq: int = 0
        self._mode_sync_lock = threading.Lock()
        self._active_workspace: str = "/root/workspace"
        self._active_usage: dict = {}
        self._active_denied_count = 0
        self._last_denied_info: dict | None = None
        self._active_mcp_names: set[str] = set()
        self._active_permission_waiters: dict[str, queue.Queue] = {}
        self._pending_permission_meta: dict[str, dict] = {}
        self._denied_request_ids: set[str] = set()
        self._perm_lock = threading.Lock()
        self._last_activity_mono: float = 0.0
        self._cancel_event = threading.Event()

        # Live thinking & tool step tracking matched strictly by ID
        self._active_thinking_id: str | None = None
        self._active_thinking_text: str = ""
        self._active_thinking_heading: str = ""
        self._active_thinking_start: float = 0.0
        self._acp_emitted_thought_this_turn: bool = False
        self._seen_transcript_thoughts: set[str] = set()
        self._emitted_images: set[str] = set()
        self._emitted_image_hashes: set[str] = set()
        self._emitted_image_name_sizes: set[tuple[str, int]] = set()
        self._saw_generate_image_tool_this_turn: bool = False
        self._turn_started_wall: float = 0.0
        self._tool_states: dict[str, dict] = {}
        self._subagent_states: dict[str, dict] = {}
        self._subagent_by_child_id: dict[str, str] = {}
        self._runner_help_cache: str | None = None

    def mask(self, text: str) -> str:
        out = self._base_mask(text) if text else ""
        if out and self._turn_secrets:
            for secret in sorted((s for s in self._turn_secrets if len(s) >= 4), key=len, reverse=True):
                out = out.replace(secret, "[REDACTED]")
        return out

    def is_alive(self) -> bool:
        return self._proc is not None and self._proc.poll() is None

    def get_stderr_tail(self) -> str:
        return self.mask("".join(self._stderr_tail)).strip()[-4000:]

    def get_diagnostics(self) -> dict:
        ver = ""
        try:
            res = subprocess.run(
                [self.binary, "--version"],
                env=self.env_builder(),
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                text=True,
                timeout=8,
            )
            ver = (res.stdout or "").strip()
        except Exception as exc:
            ver = f"error: {exc}"
        return {
            "agent_id": "agy",
            "version": self.mask(ver),
            "acp_alive": self.is_alive(),
            "active_policy": self._active_policy,
            "active_acp_mode": self._active_acp_mode,
            "mcp_servers_count": len(self._active_mcp_names),
            "mcp_server_names": sorted(self._active_mcp_names),
            "agy_settings_permissions": _read_agy_settings_permissions(),
            "permission_events": list(self._permission_log),
            "initialize": json.loads(self.mask(json.dumps(self.init_result))) if self.init_result else None,
            "last_stderr": self.get_stderr_tail(),
        }

    def ensure_started(self, cwd: str) -> tuple[bool, str]:
        with self._lock:
            if self.is_alive() and self.init_result is not None:
                return True, ""
            self._shutdown_locked()
            self._stderr_tail.clear()
            try:
                proc = subprocess.Popen(
                    [self.binary, "acp", "--stdio"],
                    cwd=cwd if os.path.isdir(cwd) else "/root/workspace",
                    env=self.env_builder(),
                    stdin=subprocess.PIPE,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.PIPE,
                    text=True,
                    bufsize=1,
                    start_new_session=True,
                )
            except Exception as exc:
                return False, self.mask(f"Failed to launch agy acp --stdio: {exc}")

            self._proc = proc
            self._reader_thread = threading.Thread(target=self._read_stdout_loop, args=(proc,), daemon=True)
            self._stderr_thread = threading.Thread(target=self._read_stderr_loop, args=(proc,), daemon=True)
            self._reader_thread.start()
            self._stderr_thread.start()

        resp, err = self._rpc(
            "initialize",
            {
                "protocolVersion": 1,
                "clientCapabilities": {
                    "fs": {"readTextFile": False, "writeTextFile": False},
                    "terminal": False,
                },
                "clientInfo": {"name": "codegram", "version": "1.0.1"},
            },
            timeout=25.0,
        )
        if err or not isinstance(resp, dict):
            detail = err or "empty initialize response"
            stderr = self.get_stderr_tail()
            msg = f"agy acp initialize failed: {detail}"
            if stderr:
                msg += f"\n{stderr}"
            return False, self.mask(msg)

        result = resp.get("result")
        if not isinstance(result, dict):
            return False, self.mask(f"agy acp initialize returned unexpected payload: {resp}")

        self.init_result = result
        caps = result.get("agentCapabilities") or {}
        if isinstance(caps, dict):
            self.load_session = bool(caps.get("loadSession") or caps.get("load_session"))
            pcaps = caps.get("promptCapabilities") or {}
            if isinstance(pcaps, dict):
                self.supports_image = bool(pcaps.get("image"))
        return True, ""

    def _binary_supports_flag(self, flag: str) -> bool:
        if self._runner_help_cache is None:
            try:
                res = subprocess.run(
                    [self.binary, "--help"],
                    env=self.env_builder(),
                    stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT,
                    text=True,
                    timeout=8,
                )
                self._runner_help_cache = res.stdout or ""
            except Exception:
                self._runner_help_cache = ""
        return flag in self._runner_help_cache

    def _acp_advertises_generate_image(self) -> bool:
        """Checks whether the active ACP session advertises generate_image (or alias)."""
        haystack = json.dumps({
            "init": self.init_result or {},
            "configs": self._session_configs,
        }).lower()
        return any(k in haystack for k in (BuiltinTools.GENERATE_IMAGE, "create_image", "imagen", "image_gen"))

    def _run_headless_generate_image_fallback(
        self,
        prompt_text: str,
        workspace: str,
        model_id: str,
        auth_active: bool,
    ) -> tuple[bool, str]:
        """Official headless `agy --print --print-timeout 120s` fallback using existing Google OAuth.
        Zero API keys, zero token interception, never runs concurrently with an active login.
        """
        if auth_active or os.environ.get("CODEGRAM_AUTH_ACTIVE") == "1":
            return False, "Cannot generate image via fallback while Antigravity sign-in is active. Finish signing in and retry."
        out_dir = _ensure_generated_dir()
        started_wall = time.time()
        fallback_prompt = (
            f"Generate the requested image using your built-in `{BuiltinTools.GENERATE_IMAGE}` tool "
            f"and save the real PNG/JPEG/WEBP file directly inside `{out_dir}/`. "
            "Do NOT create placeholder, SVG, HTML, Markdown, or renamed files. "
            "If `generate_image` is unavailable or quota fails, reply honestly with the exact error.\n\n"
            f"Request: {prompt_text}"
        )
        cmd = [self.binary, "--print", fallback_prompt]
        if self._binary_supports_flag("--print-timeout"):
            cmd += ["--print-timeout", "120s"]
        if model_id and model_id != "default" and self._binary_supports_flag("--model"):
            cmd += ["--model", model_id]
        if self._binary_supports_flag("--add-dir"):
            cmd += ["--add-dir", out_dir]

        env = self.env_builder()
        env = ensure_generate_image_in_enabled_tools(env) or env
        # Strip any accidental API keys so this strictly uses the user's existing OAuth session.
        for key in ("GEMINI_API_KEY", "GOOGLE_API_KEY", "ANTHROPIC_API_KEY", "OPENAI_API_KEY"):
            env.pop(key, None)

        try:
            proc = subprocess.run(
                cmd,
                cwd=workspace if os.path.isdir(workspace) else "/root/workspace",
                env=env,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                timeout=128,
            )
            combined = self.mask(f"{proc.stdout or ''}\n{proc.stderr or ''}").strip()
        except subprocess.TimeoutExpired:
            return False, "Image generation fallback timed out after 120s."
        except Exception as exc:
            return False, self.mask(f"Image generation fallback failed to launch: {exc}")

        before_count = len(self._emitted_images)
        self._turn_started_wall = min(self._turn_started_wall or started_wall, started_wall)
        self._scan_text_for_generated_images(combined)
        self._scan_workspace_new_images(workspace)
        self._scan_generated_dir_new_images(started_wall)
        if len(self._emitted_images) > before_count:
            return True, ""

        snippet = combined[-320:].strip() if combined else f"agy --print exited with code {proc.returncode}"
        return False, f"Image generation did not produce a valid image file (>1 KB PNG/JPEG/WEBP): {snippet}"

    def _scan_generated_dir_new_images(self, since_wall: float) -> None:
        out_dir = _ensure_generated_dir()
        if not os.path.isdir(out_dir):
            return
        for fname in os.listdir(out_dir):
            if os.path.splitext(fname)[1].lower() not in IMAGE_EXTS:
                continue
            full = os.path.join(out_dir, fname)
            try:
                if os.path.getmtime(full) >= since_wall:
                    valid, _ = is_valid_image_file(full)
                    if valid:
                        digest = _sha256_file(full)
                        self._emit_generated_image(full, fname, digest, source_path=full)
            except OSError:
                continue

    def _send(self, payload: dict) -> bool:
        proc = self._proc
        if not proc or proc.poll() is not None or not proc.stdin:
            return False
        line = json.dumps(payload, ensure_ascii=False)
        with self._write_lock:
            try:
                proc.stdin.write(line + "\n")
                proc.stdin.flush()
                return True
            except OSError:
                return False

    def _rpc(self, method: str, params: dict, timeout: float = 120.0) -> tuple[dict | None, str]:
        with self._pending_lock:
            rid = self._next_id
            self._next_id += 1
            q: queue.Queue = queue.Queue()
            self._pending_rpcs[rid] = q

        if not self._send({"jsonrpc": "2.0", "id": rid, "method": method, "params": params}):
            with self._pending_lock:
                self._pending_rpcs.pop(rid, None)
            return None, f"ACP stdin closed before sending {method}"

        try:
            resp = q.get(timeout=timeout)
        except queue.Empty:
            with self._pending_lock:
                self._pending_rpcs.pop(rid, None)
            return None, f"ACP request '{method}' timed out after {int(timeout)}s"

        if resp is None:
            return None, f"agy acp process exited during '{method}'"
        if "error" in resp and resp["error"]:
            err_obj = resp["error"]
            if isinstance(err_obj, dict):
                return resp, str(err_obj.get("message") or json.dumps(err_obj))
            return resp, str(err_obj)
        return resp, ""

    def _read_stderr_loop(self, proc: subprocess.Popen) -> None:
        if not proc.stderr:
            return
        for line in proc.stderr:
            self._stderr_tail.append(self.mask(line))

    def _read_stdout_loop(self, proc: subprocess.Popen) -> None:
        try:
            if proc.stdout:
                while True:
                    raw = proc.stdout.readline()
                    if not raw:
                        break
                    line = raw.strip()
                    if not line:
                        continue
                    try:
                        obj = json.loads(line)
                    except json.JSONDecodeError:
                        self._stderr_tail.append(self.mask(line + "\n"))
                        continue
                    self._dispatch_incoming(obj)
        finally:
            with self._pending_lock:
                for q in self._pending_rpcs.values():
                    q.put(None)
                self._pending_rpcs.clear()
            with self._perm_lock:
                for q in self._active_permission_waiters.values():
                    q.put("__cancelled__")
                self._active_permission_waiters.clear()

    def _dispatch_incoming(self, obj: dict) -> None:
        method = obj.get("method")
        if method == "session/update":
            self._handle_session_update(obj.get("params") or {})
            return
        if method == "session/request_permission":
            threading.Thread(
                target=self._handle_permission_request,
                args=(obj.get("id"), obj.get("params") or {}),
                daemon=True,
            ).start()
            return
        if "id" in obj and ("result" in obj or "error" in obj):
            rid = obj.get("id")
            with self._pending_lock:
                q = self._pending_rpcs.pop(rid, None)
            if q:
                q.put(obj)

    def _finalize_active_thinking(self) -> None:
        tid = self._active_thinking_id
        if not tid and not self._active_thinking_text:
            return
        duration_ms = 0
        if self._active_thinking_start > 0.0:
            duration_ms = max(0, int((time.monotonic() - self._active_thinking_start) * 1000))
        emitted_any = bool(self._active_thinking_text)
        self._active_thinking_id = None
        self._active_thinking_text = ""
        self._active_thinking_start = 0.0
        if emitted_any:
            final_text = self.mask(self._active_thinking_text)
            self._active_thinking_id = None
            self._active_thinking_text = ""
            self._active_thinking_start = 0.0
            self.emit({
                "type": "thought_done",
                "duration_ms": duration_ms,
                "durationMs": duration_ms,
                "text": final_text,
                "timestamp_ms": int(time.time() * 1000),
            })
        else:
            self._active_thinking_id = None
            self._active_thinking_text = ""
            self._active_thinking_start = 0.0

    def _touch_activity(self) -> None:
        self._last_activity_mono = time.monotonic()

    def _rpc_with_activity_timeout(
        self,
        method: str,
        params: dict,
        idle_timeout: float = SESSION_PROMPT_IDLE_TIMEOUT_SEC,
        hard_cap: float = SESSION_PROMPT_HARD_CAP_SEC,
        poll_interval: float = 0.25,
    ) -> tuple[dict | None, str]:
        """Waits on an RPC using an activity-based idle timeout plus a hard safety cap.
        Aborts promptly on user Stop/Cancel (`self._cancel_event`).
        """
        with self._pending_lock:
            rid = self._next_id
            self._next_id += 1
            q: queue.Queue = queue.Queue()
            self._pending_rpcs[rid] = q

        if not self._send({"jsonrpc": "2.0", "id": rid, "method": method, "params": params}):
            with self._pending_lock:
                self._pending_rpcs.pop(rid, None)
            return None, f"ACP stdin closed before sending {method}"

        start_mono = time.monotonic()
        self._last_activity_mono = start_mono
        resp = None
        while True:
            if self._cancel_event.is_set():
                try:
                    resp = q.get(timeout=0.75)
                except queue.Empty:
                    with self._pending_lock:
                        self._pending_rpcs.pop(rid, None)
                    return {"result": {"stopReason": "cancelled"}}, ""
                break
            now = time.monotonic()
            remaining_cap = hard_cap - (now - start_mono)
            if remaining_cap <= 0:
                with self._pending_lock:
                    self._pending_rpcs.pop(rid, None)
                sid = self._active_acp_sid
                if sid and self.is_alive():
                    self._send({"jsonrpc": "2.0", "method": "session/cancel", "params": {"sessionId": sid}})
                return None, f"ACP request '{method}' exceeded hard cap of {int(hard_cap)}s"
            remaining_idle = idle_timeout - (now - self._last_activity_mono)
            if remaining_idle <= 0:
                with self._pending_lock:
                    self._pending_rpcs.pop(rid, None)
                sid = self._active_acp_sid
                if sid and self.is_alive():
                    self._send({"jsonrpc": "2.0", "method": "session/cancel", "params": {"sessionId": sid}})
                return None, f"ACP request '{method}' timed out after {int(idle_timeout)}s idle"
            wait_s = max(0.01, min(poll_interval, remaining_idle, remaining_cap))
            try:
                resp = q.get(timeout=wait_s)
                break
            except queue.Empty:
                continue

        if resp is None:
            return None, f"agy acp process exited during '{method}'"
        if "error" in resp and resp["error"]:
            err_obj = resp["error"]
            if isinstance(err_obj, dict):
                return resp, str(err_obj.get("message") or json.dumps(err_obj))
            return resp, str(err_obj)
        return resp, ""

    def _emit_thought_delta(self, raw_chunk: str, from_transcript: bool = False) -> None:
        if not raw_chunk:
            return
        self._touch_activity()
        cleaned = self.mask(raw_chunk)
        if not cleaned.strip() and not cleaned:
            return
        if from_transcript:
            if self._acp_emitted_thought_this_turn:
                return
            key = cleaned.strip()[:120]
            if key in self._seen_transcript_thoughts:
                return
            self._seen_transcript_thoughts.add(key)
        else:
            self._acp_emitted_thought_this_turn = True

        if self._active_thinking_start <= 0.0:
            self._active_thinking_start = time.monotonic()
        self._active_thinking_text += cleaned
        heading = extract_thought_heading(self._active_thinking_text)
        if heading:
            self._active_thinking_heading = heading
        elapsed_ms = int((time.monotonic() - self._active_thinking_start) * 1000)
        self.emit({
            "type": "thought_delta",
            "text": cleaned,
            "heading": self._active_thinking_heading,
            "elapsed_ms": elapsed_ms,
            "timestamp_ms": int(time.time() * 1000),
        })

    def _emit_generated_image(self, local_path: str, alt: str = "", content_hash: str = "", source_path: str = "") -> None:
        valid, _ = is_valid_image_file(local_path)
        if not valid:
            return
        try:
            size_bytes = os.path.getsize(local_path)
        except OSError:
            return
        if size_bytes <= MIN_VALID_IMAGE_BYTES:
            return
        real = os.path.realpath(local_path)
        src_real = os.path.realpath(source_path) if source_path else real
        digest = content_hash or _sha256_file(real)
        label = alt or os.path.basename(src_real)
        name_size = (os.path.basename(label).lower(), size_bytes)
        if real in self._emitted_images or src_real in self._emitted_images:
            return
        if digest and digest in self._emitted_image_hashes:
            return
        if name_size in self._emitted_image_name_sizes:
            return
        self._emitted_images.add(real)
        self._emitted_images.add(src_real)
        if digest:
            self._emitted_image_hashes.add(digest)
        self._emitted_image_name_sizes.add(name_size)
        self.emit({
            "type": "generated_image",
            "local_path": local_path,
            "alt": label,
        })

    def _scan_text_for_generated_images(self, text: str) -> None:
        if not text:
            return
        candidates: list[tuple[str, str]] = []
        for m in MD_IMAGE_LINK_RE.finditer(text):
            candidates.append((m.group(2), m.group(1)))
        for match in IMAGE_PATH_RE.findall(text):
            candidates.append((match, ""))
        for raw_path, alt in candidates:
            path = urllib.parse.unquote(raw_path).split("?", 1)[0].split("#", 1)[0].strip()
            if not path or ".." in path or not os.path.isfile(path):
                continue
            try:
                if self._turn_started_wall > 0.0 and os.path.getmtime(path) >= self._turn_started_wall:
                    saved = copy_generated_image_file(path, alt or os.path.basename(path))
                    if saved:
                        self._emit_generated_image(saved[0], saved[1], saved[2], source_path=path)
            except OSError:
                continue

    def _scan_content_list_for_images(self, items) -> None:
        if not isinstance(items, list):
            return
        for item in items:
            if not isinstance(item, dict):
                continue
            inner = item.get("content") if isinstance(item.get("content"), dict) else item
            if inner.get("type") == "image" and isinstance(inner.get("data"), str):
                saved = save_generated_image_base64(
                    inner["data"],
                    str(inner.get("mimeType") or inner.get("mime_type") or "image/png"),
                    str(inner.get("alt") or inner.get("name") or "Generated image"),
                )
                if saved:
                    self._emit_generated_image(saved[0], saved[1], saved[2])

    def _scan_workspace_new_images(self, workspace: str) -> None:
        for root_dir in (workspace, "/tmp"):
            if not root_dir or not os.path.isdir(root_dir):
                continue
            for dirpath, dirnames, filenames in os.walk(root_dir):
                # Skip deep build/cache directories
                dirnames[:] = [d for d in dirnames if d not in (".git", "node_modules", ".gradle", ".codegram_shadow", ".codegram_uploads")]
                if dirpath.count(os.sep) - root_dir.count(os.sep) > 3:
                    dirnames[:] = []
                for fname in filenames:
                    if os.path.splitext(fname)[1].lower() not in IMAGE_EXTS:
                        continue
                    full = os.path.join(dirpath, fname)
                    try:
                        if self._turn_started_wall > 0.0 and os.path.getmtime(full) >= self._turn_started_wall:
                            saved = copy_generated_image_file(full, fname)
                            if saved:
                                self._emit_generated_image(saved[0], saved[1], saved[2], source_path=full)
                    except OSError:
                        continue

    def _emit_plan_entries(self, entries: list[dict]) -> None:
        payload: dict = {"type": "plan", "entries": entries}
        conv_id = getattr(self, "_active_conv_id", "")
        if conv_id:
            payload["session_id"] = conv_id
        self.emit(payload)

    def _emit_subagent_state(self, rec: dict) -> None:
        child_tools = rec.get("child_tools") or {}
        tool_count = len(child_tools)
        failed_count = sum(1 for v in child_tools.values() if v.get("status") == "error")
        running_tools = [v.get("summary", "") for v in child_tools.values() if v.get("status") == "running"]
        active_tool = next((s for s in reversed(running_tools) if s), "")
        parent_status = rec.get("parent_status", "running")
        if running_tools:
            status = "running"
        elif rec.get("awaiting_child") and tool_count == 0 and parent_status == "done":
            status = "running"
        elif parent_status == "error":
            status = "error"
        elif parent_status == "stopped":
            status = "stopped"
        elif parent_status == "done":
            status = "done"
        else:
            status = "running"

        last_output = str(rec.get("last_output") or "")
        if active_tool:
            summary = active_tool
        elif last_output:
            summary = last_output
        elif tool_count > 0:
            summary = f"{tool_count} tool call{'s' if tool_count != 1 else ''}"
        elif rec.get("type_name"):
            summary = f"Type: {rec['type_name']}"
        else:
            summary = "Delegated sub-task"

        payload: dict = {
            "type": "subagent_update",
            "id": rec["id"],
            "child_id": rec.get("child_id", ""),
            "role": rec.get("role") or (f"Subagent {rec['id'][:8]}"),
            "type_name": rec.get("type_name", ""),
            "prompt_preview": rec.get("prompt_preview", ""),
            "status": status,
            "summary": summary[:220],
            "tool_count": tool_count,
            "failed_tool_count": failed_count,
            "active_tool": active_tool[:180],
            "last_output": last_output[:240],
            "started_at_ms": int(rec.get("started_at_ms") or 0),
        }
        conv_id = getattr(self, "_active_conv_id", "")
        if conv_id:
            payload["session_id"] = conv_id
        sig = json.dumps(payload, sort_keys=True, ensure_ascii=False)
        if sig != rec.get("last_sig", ""):
            rec["last_sig"] = sig
            self.emit(payload)

    def _track_subagent_event(self, tid: str, st: dict, args_obj: object, out_txt: str) -> None:
        if _is_invoke_subagent_tool(st.get("name", "")):
            info = _extract_subagent_info_from_invoke(args_obj, out_txt, self.mask)
            rec = self._subagent_states.get(tid)
            if rec is None:
                rec = {
                    "id": tid,
                    "child_id": "",
                    "role": "",
                    "type_name": "",
                    "prompt_preview": "",
                    "parent_status": "running",
                    "awaiting_child": False,
                    "child_tools": {},
                    "last_output": "",
                    "started_at_ms": int(time.time() * 1000),
                    "last_sig": "",
                }
                self._subagent_states[tid] = rec
            if info["role"]:
                rec["role"] = info["role"]
            if info["type_name"]:
                rec["type_name"] = info["type_name"]
            if info["prompt_preview"]:
                rec["prompt_preview"] = info["prompt_preview"]
            if info["child_id"]:
                rec["child_id"] = info["child_id"]
                self._subagent_by_child_id[info["child_id"]] = tid
            rec["parent_status"] = st.get("status") or "running"
            low_out = (out_txt or "").lower()
            if rec["parent_status"] == "done" and (
                rec["child_id"] or "background" in low_out or "conversation" in low_out
            ):
                rec["awaiting_child"] = True
            if out_txt:
                rec["last_output"] = self.mask(out_txt.strip().replace("\n", " "))[:240]
            self._emit_subagent_state(rec)
            return

        prefix = _extract_subagent_child_prefix(tid)
        if not prefix:
            return
        parent_key = self._subagent_by_child_id.get(prefix)
        if not parent_key:
            if prefix in self._subagent_states:
                parent_key = prefix
            else:
                for cand_key in reversed(list(self._subagent_states.keys())):
                    cand = self._subagent_states[cand_key]
                    if not cand.get("child_id"):
                        cand["child_id"] = prefix
                        self._subagent_by_child_id[prefix] = cand_key
                        parent_key = cand_key
                        break
        if parent_key and parent_key in self._subagent_states:
            rec = self._subagent_states[parent_key]
        else:
            rec = {
                "id": prefix,
                "child_id": prefix,
                "role": f"Subagent {prefix[:8]}",
                "type_name": "",
                "prompt_preview": "",
                "parent_status": "running",
                "awaiting_child": False,
                "child_tools": {},
                "last_output": "",
                "started_at_ms": int(time.time() * 1000),
                "last_sig": "",
            }
            self._subagent_states[prefix] = rec
            self._subagent_by_child_id[prefix] = prefix

        rec["awaiting_child"] = False
        tool_summary = self.mask(st.get("summary") or st.get("title") or st.get("name") or "tool")[:180]
        rec["child_tools"][tid] = {
            "summary": tool_summary,
            "status": st.get("status") or "running",
        }
        if out_txt:
            rec["last_output"] = self.mask(out_txt.strip().replace("\n", " "))[:240]
        self._emit_subagent_state(rec)

    def _handle_session_update(self, params: dict) -> None:
        # Strict gate: drop ALL historical replay notifications emitted during session/load
        # (agent_thought_chunk, tool_call, tool_call_update, plan, agent_message_chunk)
        # before the new session/prompt call begins.
        if not self._accepting_prompt_output:
            return
        self._touch_activity()
        update = params.get("update")
        if not isinstance(update, dict):
            return
        kind = update.get("sessionUpdate", "")

        if kind == "agent_thought_chunk":
            content = update.get("content") or {}
            text = content.get("text") if isinstance(content, dict) else ""
            if isinstance(text, str) and text:
                msg_id = str(update.get("messageId") or "thought")
                tid = f"think-{msg_id}"
                if self._active_thinking_id != tid:
                    self._active_thinking_id = tid
                    if self._active_thinking_start <= 0.0:
                        self._active_thinking_start = time.monotonic()
                self._emit_thought_delta(text, from_transcript=False)
            return

        if kind == "agent_message_chunk":
            self._finalize_active_thinking()
            content = update.get("content") or {}
            if isinstance(content, dict) and content.get("type") == "image" and isinstance(content.get("data"), str):
                saved = save_generated_image_base64(
                    content["data"],
                    str(content.get("mimeType") or content.get("mime_type") or "image/png"),
                    str(content.get("alt") or "Generated image"),
                )
                if saved:
                    self._emit_generated_image(saved[0], saved[1], saved[2])
                return
            text = content.get("text") if isinstance(content, dict) else ""
            if isinstance(text, str) and text:
                if not self._active_turn_id:
                    return
                cleaned = self.mask(text)
                self._turn_text_buffer += cleaned
                self._active_usage["output_chars"] = self._active_usage.get("output_chars", 0) + len(cleaned)
                # Emit token immediately before any disk image-path stat scanning.
                self.emit({
                    "type": "token",
                    "text": cleaned,
                    "turn_id": self._active_turn_id,
                })
                low_cleaned = cleaned.lower()
                if any(ext in low_cleaned for ext in IMAGE_EXTS):
                    self._scan_text_for_generated_images(cleaned)
            return

        if kind == "plan":
            entries = update.get("entries")
            if not isinstance(entries, list):
                entries = update.get("steps")
            if isinstance(entries, list):
                cleaned_entries = _normalize_plan_entries(entries, self.mask)
                self._emit_plan_entries(cleaned_entries)
            return

        if kind in ("tool_call", "tool_call_update"):
            self._finalize_active_thinking()
            tid = str(update.get("toolCallId") or update.get("id") or "")
            if not tid:
                tid = f"tool-{len(self._tool_states) + 1}"
            st = self._tool_states.get(tid)
            is_new = st is None
            if st is None:
                st = {
                    "id": tid,
                    "name": "",
                    "kind": "",
                    "title": "",
                    "summary": "",
                    "command": "",
                    "cwd": self._active_workspace,
                    "output": "",
                    "emitted_output_len": 0,
                    "diff_text": "",
                    "exit_code": None,
                    "started_at": time.monotonic(),
                    "status": "running",
                    "ended_emitted": False,
                    "explore_emitted": False,
                    "cmd_started_emitted": False,
                    "last_plan_sig": "",
                }
                self._tool_states[tid] = st

            if update.get("name"):
                st["name"] = str(update["name"])
            if update.get("kind"):
                st["kind"] = str(update["kind"]).lower()
            if update.get("title"):
                st["title"] = str(update["title"]).strip()
            args_obj = update.get("args") or update.get("rawInput") or {}
            if _is_plan_tool(st["name"], st["kind"]):
                plan_entries = _extract_plan_entries_from_tool(args_obj, update, self.mask)
                if plan_entries:
                    sig = json.dumps(plan_entries, sort_keys=True, ensure_ascii=False)
                    if sig != st.get("last_plan_sig", ""):
                        st["last_plan_sig"] = sig
                        self._emit_plan_entries(plan_entries)
                return
            summary, detail = summarize_tool_call(st["name"], args_obj if isinstance(args_obj, dict) else {}, st["title"])
            if summary:
                st["summary"] = self.mask(summary)
            if detail and not st["command"]:
                st["command"] = self.mask(detail)
            else:
                preview = format_permission_preview(update, self._active_workspace)
                if preview and not st["command"]:
                    st["command"] = self.mask(preview)
            out_txt, exit_code = _extract_tool_output_text(update)
            if out_txt:
                st["output"] = self.mask(out_txt)
                self._scan_text_for_generated_images(out_txt)
            self._scan_content_list_for_images(update.get("content"))
            if st["name"].lower() in (BuiltinTools.GENERATE_IMAGE, "create_image", "write_file", "write_to_file"):
                if st["name"].lower() in (BuiltinTools.GENERATE_IMAGE, "create_image", "image_gen", "imagen"):
                    self._saw_generate_image_tool_this_turn = True
                self._scan_text_for_generated_images(st["command"])
            if exit_code is not None:
                st["exit_code"] = exit_code
            diff_txt = _extract_diff_text(update)
            if diff_txt:
                st["diff_text"] = self.mask(diff_txt)

            status_raw = str(update.get("status") or "").lower()
            if status_raw:
                st["status"] = when_status(status_raw)
            self._track_subagent_event(tid, st, args_obj, out_txt)
            elapsed_ms = int((time.monotonic() - st["started_at"]) * 1000)
            category = _classify_tool_category(st["name"], st["kind"])
            raw_paths = _extract_paths(args_obj if isinstance(args_obj, dict) else {})
            target_path = raw_paths[0] if raw_paths else (st["command"] if category in ("explore", "edit") else "")

            # Emit real structured execution-tree events strictly from live ACP tool_call/tool_call_update
            if category == "explore" and not st["explore_emitted"] and target_path:
                st["explore_emitted"] = True
                self.emit({
                    "type": "file_explore",
                    "id": tid,
                    "path": self.mask(target_path),
                    "action": _explore_action_label(st["name"], st["kind"]),
                })
            elif category == "command":
                if not st["cmd_started_emitted"]:
                    st["cmd_started_emitted"] = True
                    self.emit({
                        "type": "command_start",
                        "id": tid,
                        "command": st["command"][:1000] or st["summary"],
                        "cwd": st["cwd"],
                    })
                if out_txt:
                    prev_len = int(st.get("emitted_output_len", 0))
                    if len(out_txt) > prev_len:
                        delta = self.mask(out_txt[prev_len:])
                        st["emitted_output_len"] = len(out_txt)
                        self.emit({
                            "type": "command_output",
                            "id": tid,
                            "command": st["command"][:1000] or st["summary"],
                            "stdoutDelta": delta,
                            "stderrDelta": "",
                        })

            if is_new or st["status"] == "running":
                self.emit({
                    "type": "tool_start",
                    "call_id": tid,
                    "tool": st["name"] or st["kind"] or "tool",
                    "summary": st["summary"] or st["title"] or st["name"] or "Running tool",
                    "detail": st["command"][:1000],
                    "kind": st["kind"] or "other",
                    "cwd": st["cwd"],
                })
            if st["status"] in ("done", "error", "stopped") and (not st["ended_emitted"] or out_txt or diff_txt):
                st["ended_emitted"] = True
                if category == "command":
                    self.emit({
                        "type": "command_done",
                        "id": tid,
                        "command": st["command"][:1000] or st["summary"],
                        "exitCode": st["exit_code"],
                        "durationMs": elapsed_ms,
                        "cwd": st["cwd"],
                    })
                elif category == "edit" and target_path:
                    final_diff = st["diff_text"] or _compute_real_git_diff(self._active_workspace, target_path)
                    if final_diff:
                        st["diff_text"] = self.mask(final_diff)
                    added_n, removed_n = _count_diff_lines(st["diff_text"])
                    self.emit({
                        "type": "file_edit",
                        "id": tid,
                        "path": self.mask(target_path),
                        "addedLines": added_n,
                        "removedLines": removed_n,
                        "unifiedDiff": st["diff_text"][:8000],
                    })
                # Fast in-place reveal: scan immediately when an image-gen tool completes
                # instead of waiting for trailing prose or CLI turn exit.
                if st["status"] == "done" and any(
                    k in f"{st['name']} {st['title']} {st['summary']}".lower()
                    for k in ("generate_image", "create_image", "image_gen", "imagen", "draw_image", "render_image")
                ):
                    self._scan_workspace_new_images(self._active_workspace)
                self.emit({
                    "type": "tool_end",
                    "call_id": tid,
                    "tool": st["name"] or st["kind"] or "tool",
                    "summary": st["summary"] or st["title"] or st["name"] or "Completed tool",
                    "detail": st["command"][:1000],
                    "kind": st["kind"] or "other",
                    "cwd": st["cwd"],
                    "ok": st["status"] == "done",
                    "status": st["status"],
                    "duration_ms": elapsed_ms,
                    "exit_code": st["exit_code"],
                    "output_preview": st["output"][:8000],
                    "diff_text": st["diff_text"][:4000],
                })
            return

        if kind == "usage_update":
            used = update.get("used")
            size = update.get("size")
            if isinstance(used, (int, float)) and isinstance(size, (int, float)) and size > 0:
                self._active_usage["reported_context"] = True
                self._active_usage["context_percent"] = min(100, max(0, int((used / size) * 100)))
                self._active_usage["context_window"] = int(size)
            meta_agy = ((update.get("_meta") or {}).get("antigravity") or {})
            tu = meta_agy.get("turnUsage")
            if isinstance(tu, dict):
                self._record_turn_usage(tu)

    def _record_turn_usage(self, tu: dict) -> None:
        inp = int(tu.get("inputTokens") or tu.get("input_tokens") or 0)
        out = int(tu.get("outputTokens") or tu.get("output_tokens") or 0)
        tot = int(tu.get("totalTokens") or tu.get("total_tokens") or (inp + out))
        if tot > 0:
            self._active_usage["reported"] = True
            self._active_usage["input_tokens"] = inp
            self._active_usage["output_tokens"] = out
            self._active_usage["total_tokens"] = tot

    def _log_permission_event(self, tool_name: str, preview: str, decision: str, option_id: str | None) -> None:
        self._permission_log.append({
            "ts": int(time.time()),
            "policy": self._active_policy,
            "acp_mode": self._active_acp_mode,
            "tool": tool_name,
            "preview": self.mask(preview[:180]),
            "decision": decision,
            "option_id": option_id,
        })

    def _handle_permission_request(self, rpc_id, params: dict) -> None:
        self._touch_activity()
        tool_call = params.get("toolCall") if isinstance(params.get("toolCall"), dict) else {}
        options = params.get("options") if isinstance(params.get("options"), list) else []
        workspace = self._active_workspace
        tool_name = str(tool_call.get("name") or "")
        preview = self.mask(format_permission_preview(tool_call, workspace))
        with self._perm_lock:
            current_policy = self._active_policy
        decision_mode, auto_opt_id = decide_permission_policy(
            tool_call, options, workspace, current_policy, active_mcp_names=self._active_mcp_names
        )
        if decision_mode == "auto_allow":
            if auto_opt_id:
                self._log_permission_event(tool_name, preview, f"auto_allow({current_policy})", auto_opt_id)
                self._send({
                    "jsonrpc": "2.0",
                    "id": rpc_id,
                    "result": {"outcome": {"outcome": "selected", "optionId": auto_opt_id}},
                })
            else:
                self._active_denied_count += 1
                self._last_denied_info = {
                    "tool": tool_name,
                    "preview": preview,
                    "reason": "auto_cancel_no_allow_option",
                    "policy": current_policy,
                }
                self._log_permission_event(tool_name, preview, "auto_cancel_no_allow_option", None)
                self._send({
                    "jsonrpc": "2.0",
                    "id": rpc_id,
                    "result": {"outcome": {"outcome": "cancelled"}},
                })
            return

        req_id = f"acp-{rpc_id}"
        q: queue.Queue = queue.Queue()
        with self._perm_lock:
            # Re-check policy atomically under lock in case a mid-turn update landed concurrently.
            latest_policy = self._active_policy
            late_mode, late_opt = decide_permission_policy(
                tool_call, options, workspace, latest_policy, active_mcp_names=self._active_mcp_names
            )
            if late_mode == "auto_allow" and late_opt and req_id not in self._denied_request_ids:
                self._log_permission_event(tool_name, preview, f"auto_allow_mid_turn({latest_policy})", late_opt)
                self._send({
                    "jsonrpc": "2.0",
                    "id": rpc_id,
                    "result": {"outcome": {"outcome": "selected", "optionId": late_opt}},
                })
                return
            self._active_permission_waiters[req_id] = q
            self._pending_permission_meta[req_id] = {
                "tool_call": tool_call,
                "options": options,
                "workspace": workspace,
                "tool_name": tool_name,
                "preview": preview,
                "resolved": False,
            }

        self.emit({
            "type": "approval_request",
            "request_id": req_id,
            "session_id": str(self._active_conv_id or ""),
            "command": preview,
            "cwd": workspace,
            "tool_name": tool_name,
            "tool_kind": str(tool_call.get("kind") or ""),
            "options": [
                {
                    "option_id": str(o.get("optionId", "")),
                    "name": str(o.get("name", "")),
                    "kind": str(o.get("kind", "")),
                }
                for o in options if isinstance(o, dict)
            ],
        })

        try:
            answer = q.get(timeout=300)
        except queue.Empty:
            answer = "__cancelled__"
        finally:
            with self._perm_lock:
                self._active_permission_waiters.pop(req_id, None)
                self._pending_permission_meta.pop(req_id, None)

        if answer == "__cancelled__" or not answer:
            self._active_denied_count += 1
            self._last_denied_info = {
                "tool": tool_name,
                "preview": preview,
                "reason": "cancelled_or_timeout",
                "policy": self._active_policy,
            }
            self._log_permission_event(tool_name, preview, "cancelled_or_timeout", None)
            self._send({"jsonrpc": "2.0", "id": rpc_id, "result": {"outcome": {"outcome": "cancelled"}}})
            return

        chosen: str | None = None
        valid_ids = {str(o.get("optionId", "")) for o in options if isinstance(o, dict)}
        if answer in valid_ids:
            chosen = answer
        elif answer in ("allow_once", "allow_session", "allow"):
            chosen = pick_option_id(options, want_allow=True)
        elif answer in ("deny", "reject"):
            chosen = pick_option_id(options, want_allow=False)

        if not chosen:
            self._active_denied_count += 1
            self._last_denied_info = {
                "tool": tool_name,
                "preview": preview,
                "reason": "invalid_option_cancelled",
                "policy": self._active_policy,
            }
            self._log_permission_event(tool_name, preview, "invalid_option_cancelled", None)
            self._send({"jsonrpc": "2.0", "id": rpc_id, "result": {"outcome": {"outcome": "cancelled"}}})
            return

        chosen_kind = next(
            (str(o.get("kind", "")).lower() for o in options if isinstance(o, dict) and str(o.get("optionId", "")) == chosen),
            "",
        )
        is_deny = chosen_kind.startswith("reject") or chosen_kind.startswith("deny") or chosen.lower() in ("deny", "reject")
        if is_deny:
            self._active_denied_count += 1
            self._last_denied_info = {
                "tool": tool_name,
                "preview": preview,
                "reason": "user_deny",
                "policy": self._active_policy,
            }
        self._log_permission_event(tool_name, preview, "user_deny" if is_deny else "user_allow", chosen)

        self._send({
            "jsonrpc": "2.0",
            "id": rpc_id,
            "result": {"outcome": {"outcome": "selected", "optionId": chosen}},
        })

    def _sync_acp_mode_for_version(self, sid: str, policy_norm: str, target_version: int) -> None:
        if not sid or not self.is_alive():
            return
        with self._mode_sync_lock:
            with self._perm_lock:
                if target_version < self._policy_version:
                    return
                latest_policy = self._active_policy
            configs = self._session_configs.get(sid) or []
            for cfg in configs:
                if not isinstance(cfg, dict) or str(cfg.get("id") or "") != "mode":
                    continue
                opts = cfg.get("options") or []
                valid_vals = {str(o.get("value")) for o in opts if isinstance(o, dict)}
                is_full = latest_policy in FULL_ACCESS_MODES
                target_mode = "auto" if (is_full and "auto" in valid_vals) else "default"
                if target_mode in valid_vals and str(cfg.get("currentValue") or "") != target_mode:
                    self._rpc(
                        "session/set_config_option",
                        {"sessionId": sid, "configId": "mode", "value": target_mode},
                        timeout=10.0,
                    )
                    cfg["currentValue"] = target_mode
                self._active_acp_mode = str(cfg.get("currentValue") or target_mode)

    def set_approval_policy(self, new_policy: str, policy_seq: int = 0) -> int:
        """Thread-safely updates approval policy mid-turn and auto-resolves eligible pending cards.
        Never overrides a request the user has already denied. Ignores stale policy_seq updates.
        """
        policy_norm = str(new_policy or "ask").lower().strip()
        auto_resolved = 0
        sid_to_sync: str | None = None
        new_version = 0
        with self._perm_lock:
            if policy_seq > 0 and policy_seq < self._policy_seq:
                return 0
            if policy_seq > 0:
                self._policy_seq = policy_seq
            self._policy_version += 1
            new_version = self._policy_version
            self._active_policy = policy_norm
            self._log_permission_event("policy_sync", f"seq={policy_seq} ver={new_version}", f"policy_set({policy_norm})", None)
            sid_to_sync = self._active_acp_sid
            for req_id, meta in list(self._pending_permission_meta.items()):
                if meta.get("resolved") or req_id in self._denied_request_ids:
                    continue
                q = self._active_permission_waiters.get(req_id)
                if q is None:
                    continue
                d_mode, opt_id = decide_permission_policy(
                    meta["tool_call"],
                    meta["options"],
                    meta["workspace"],
                    policy_norm,
                    active_mcp_names=self._active_mcp_names,
                )
                if d_mode == "auto_allow" and opt_id:
                    meta["resolved"] = True
                    self._log_permission_event(
                        meta.get("tool_name", ""),
                        meta.get("preview", ""),
                        f"auto_allow_mid_turn({policy_norm})",
                        opt_id,
                    )
                    q.put(opt_id)
                    auto_resolved += 1

        # Push updated mode option to the live ACP session asynchronously without blocking stdin loop.
        if sid_to_sync and self.is_alive():
            threading.Thread(
                target=self._sync_acp_mode_for_version,
                args=(sid_to_sync, policy_norm, new_version),
                daemon=True,
            ).start()
        return auto_resolved

    def answer_permission(self, request_id: str, decision: str) -> bool:
        with self._perm_lock:
            q = self._active_permission_waiters.get(request_id)
            meta = self._pending_permission_meta.get(request_id)
            dec_low = str(decision or "").lower().strip()
            options = meta.get("options", []) if meta else []
            chosen_kind = next(
                (str(o.get("kind", "")).lower() for o in options if isinstance(o, dict) and str(o.get("optionId", "")) == decision),
                "",
            )
            is_deny = (
                not dec_low
                or dec_low in ("deny", "reject", "__cancelled__", "cancel")
                or chosen_kind.startswith("reject")
                or chosen_kind.startswith("deny")
            )
            if is_deny:
                self._denied_request_ids.add(request_id)
            if meta is not None:
                if meta.get("resolved"):
                    return False
                meta["resolved"] = True
        if q:
            q.put(decision)
            return True
        return False

    def cancel_active(self) -> bool:
        self._cancel_event.set()
        with self._perm_lock:
            for q in self._active_permission_waiters.values():
                q.put("__cancelled__")
        self._finalize_active_thinking()
        sid = self._active_acp_sid
        if sid and self.is_alive():
            self._send({"jsonrpc": "2.0", "method": "session/cancel", "params": {"sessionId": sid}})
            return True
        return False

    def _validate_mcp_server_entries(self, raw_servers: list[dict], collect_secrets: bool = False) -> list[dict]:
        """Validates approved stdio MCP server specs strictly (no shells, no ports, no unsafe flags)."""
        approved_cmds = {
            "node",
            "python3",
            "npx",
            "uvx",
            "/root/.codegram/runtimes/node24/bin/node",
            "/root/.codegram/runtimes/node24/bin/npx",
            "/root/.codegram/runtimes/uv/uvx",
        }
        forbidden_args = {
            "--allow-private-ips",
            "--transport=streamable-http",
            "--transport=sse",
            "--sse",
            "--ignore-scripts=false",
        }
        allowed_roots = (
            "/root/.codegram/plugins/",
            "/root/.codegram/runtimes/",
        )
        shared_mcp_env = shared_env_for_mcp(os.environ)
        home_dir = shared_mcp_env.get("HOME", "/root")
        xdg_cfg = shared_mcp_env.get("XDG_CONFIG_HOME", os.path.join(home_dir, ".config"))
        servers: list[dict] = []
        for item in raw_servers:
            if not isinstance(item, dict):
                continue
            name = str(item.get("name") or "").strip()
            cmd = str(item.get("command") or "").strip()
            args = item.get("args")
            if not name or cmd not in approved_cmds or not isinstance(args, list) or not args:
                continue
            base_cmd = os.path.basename(cmd)
            str_args = [str(a) for a in args]
            unsafe = False
            for idx, arg in enumerate(str_args):
                low = arg.lower().strip()
                if "\x00" in arg or "\n" in arg or "\r" in arg:
                    unsafe = True
                    break
                if low in forbidden_args or low == "--port" or low.startswith("--port=") or low == "--listen" or low.startswith("--listen="):
                    unsafe = True
                    break
                if low in ("--transport", "-t") and idx + 1 < len(str_args):
                    if str_args[idx + 1].lower().strip() in ("http", "sse", "streamable-http", "ws", "websocket"):
                        unsafe = True
                        break
                if base_cmd == "node" and low in ("-e", "--eval", "-p", "--print", "-r"):
                    unsafe = True
                    break
                if base_cmd == "python3" and low == "-c":
                    unsafe = True
                    break
                if base_cmd == "python3" and low == "-m" and idx + 1 < len(str_args) and str_args[idx + 1].lower() == "http.server":
                    unsafe = True
                    break
                if ".." in arg.replace("\\", "/").split("/"):
                    unsafe = True
                    break
            if unsafe:
                continue
            # Local script entries under plugins or isolated runtimes roots must stay canonically inside them.
            # Also allow CodeGram's single built-in zero-port browser MCP bridge script.
            if base_cmd in ("node", "python3"):
                entry = str_args[0].strip()
                is_builtin_browser = (base_cmd == "python3" and entry == "/opt/codegram/codegram_browser_mcp.py")
                if not is_builtin_browser:
                    if not any(entry.startswith(r) for r in allowed_roots) and "/.npm/_npx/" not in entry:
                        continue
                    real_entry = os.path.realpath(entry)
                    allowed_real = [os.path.realpath(r) + os.sep for r in allowed_roots] + [
                        os.path.realpath(os.path.join(home_dir, ".npm", "_npx")) + os.sep
                    ]
                    if not any(real_entry.startswith(r) for r in allowed_real):
                        continue
            env_list: list[dict] = []
            seen_env_keys: set[str] = set()
            raw_env = item.get("env")
            if isinstance(raw_env, list):
                for ev in raw_env:
                    if not isinstance(ev, dict):
                        continue
                    ek = str(ev.get("name") or "").strip()
                    ev_val = str(ev.get("value") or "")
                    if not ek or "\x00" in ev_val:
                        continue
                    env_list.append({"name": ek, "value": ev_val})
                    seen_env_keys.add(ek)
                    if collect_secrets and ek not in SHARED_ENV_KEYS and ek != "MEMORY_FILE_PATH" and len(ev_val) >= 4:
                        self._turn_secrets.append(ev_val)
            # Ensure every MCP server sees the same HOME, XDG dirs, PATH and package caches as Terminal/agy.
            for env_key, env_value in shared_mcp_env.items():
                if env_key not in seen_env_keys:
                    env_list.append({"name": env_key, "value": env_value})
            servers.append({
                "name": name,
                "command": cmd,
                "args": str_args,
                "env": env_list,
            })
        return servers

    def _load_enabled_stdio_mcp_servers(self) -> list[dict]:
        """Reads non-secret enabled zero-port stdio MCP plugin specs (fallback when no turn payload)."""
        cfg_path = os.path.expanduser("~/.codegram/plugins/enabled_stdio_mcp.json")
        if not os.path.isfile(cfg_path):
            return []
        try:
            with open(cfg_path, "r", encoding="utf-8") as fh:
                data = json.load(fh)
        except Exception:
            return []
        if not isinstance(data, list):
            return []
        return self._validate_mcp_server_entries(data, collect_secrets=False)

    def _ensure_session(
        self,
        conv_id: str,
        workspace: str,
        resume_cli_sid: str,
        mcp_plugins_override: list[dict] | None = None,
    ) -> tuple[str | None, str]:
        if mcp_plugins_override is not None:
            stdio_servers = self._validate_mcp_server_entries(mcp_plugins_override, collect_secrets=True)
        else:
            stdio_servers = self._load_enabled_stdio_mcp_servers()
        self._active_mcp_names = {str(s.get("name") or "") for s in stdio_servers if s.get("name")}
        # Hash signature so secret values never persist in debug logs or diagnostics.
        import hashlib as _hashlib
        mcp_sig = _hashlib.sha256(json.dumps(stdio_servers, sort_keys=True).encode("utf-8")).hexdigest()
        existing = self._sessions_by_conv.get(conv_id)
        prev_sig = getattr(self, "_sessions_mcp_sig", {}).get(conv_id)
        if existing and prev_sig == mcp_sig:
            return existing, ""
        if not hasattr(self, "_sessions_mcp_sig"):
            self._sessions_mcp_sig = {}
        session_env_tools = os.environ.get("CODEGRAM_ENABLED_TOOLS", "").strip()
        base_params: dict = {"cwd": workspace, "mcpServers": stdio_servers}
        if session_env_tools:
            base_params["enabled_tools"] = session_env_tools
            base_params = ensure_generate_image_in_enabled_tools(base_params) or base_params
        if resume_cli_sid and self.load_session:
            load_params = dict(base_params)
            load_params["sessionId"] = resume_cli_sid
            resp, err = self._rpc(
                "session/load",
                load_params,
                timeout=30.0,
            )
            if not err and isinstance(resp, dict) and isinstance(resp.get("result"), dict):
                self._sessions_by_conv[conv_id] = resume_cli_sid
                self._sessions_mcp_sig[conv_id] = mcp_sig
                self._session_configs[resume_cli_sid] = resp["result"].get("configOptions") or []
                return resume_cli_sid, ""

        resp, err = self._rpc(
            "session/new",
            base_params,
            timeout=30.0,
        )
        if err or not isinstance(resp, dict) or not isinstance(resp.get("result"), dict):
            stderr = self.get_stderr_tail()
            msg = f"agy acp session/new failed: {err or resp}"
            if stderr:
                msg += f"\n{stderr}"
            return None, self.mask(msg)

        result = resp["result"]
        sid = str(result.get("sessionId") or "").strip()
        if not sid:
            return None, "agy acp session/new returned no sessionId"
        self._sessions_by_conv[conv_id] = sid
        self._sessions_mcp_sig[conv_id] = mcp_sig
        self._session_configs[sid] = result.get("configOptions") or []
        modes_obj = result.get("modes") or {}
        if isinstance(modes_obj, dict) and modes_obj.get("currentModeId"):
            self._active_acp_mode = str(modes_obj["currentModeId"])
        self.emit({
            "type": "session_id",
            "session_id": conv_id,
            "agent_id": "agy",
            "cli_session_id": sid,
        })
        return sid, ""

    def _apply_config(self, acp_sid: str, model_id: str, effort: str, approval_policy: str) -> None:
        configs = self._session_configs.get(acp_sid) or []
        if not isinstance(configs, list):
            return
        base_model, eff_val = _split_model_and_effort(model_id, effort)
        for cfg in configs:
            if not isinstance(cfg, dict):
                continue
            cid = str(cfg.get("id") or "")
            current = str(cfg.get("currentValue") or "")
            opts = cfg.get("options") or []
            valid_vals = {str(o.get("value")) for o in opts if isinstance(o, dict)}
            if cid == "model" and base_model and base_model != "default" and base_model in valid_vals and base_model != current:
                self._rpc("session/set_config_option", {"sessionId": acp_sid, "configId": "model", "value": base_model}, timeout=15.0)
                cfg["currentValue"] = base_model
            elif cid == "thought_level" and eff_val:
                target_eff = eff_val
                if target_eff == "extra" and "xhigh" in valid_vals:
                    target_eff = "xhigh"
                elif target_eff == "xhigh" and "extra" in valid_vals and "xhigh" not in valid_vals:
                    target_eff = "extra"
                if target_eff in valid_vals and target_eff != current:
                    self._rpc("session/set_config_option", {"sessionId": acp_sid, "configId": "thought_level", "value": target_eff}, timeout=15.0)
                    cfg["currentValue"] = target_eff
            elif cid == "mode":
                # Always read latest live policy (never a stale turn-start snapshot).
                with self._perm_lock:
                    live_policy = self._active_policy
                is_full = str(live_policy or "").lower().strip() in FULL_ACCESS_MODES
                target_mode = "auto" if (is_full and "auto" in valid_vals) else "default"
                if target_mode in valid_vals and current != target_mode:
                    self._rpc("session/set_config_option", {"sessionId": acp_sid, "configId": "mode", "value": target_mode}, timeout=15.0)
                    cfg["currentValue"] = target_mode
                self._active_acp_mode = str(cfg.get("currentValue") or target_mode)

    def run_turn(
        self,
        conv_id: str,
        workspace: str,
        prompt_text: str,
        attachments: list[dict],
        approval_policy: str,
        model_id: str,
        effort: str,
        resume_cli_sid: str,
        turn_id: str = "",
        is_image_intent: bool = False,
        auth_active: bool = False,
        policy_seq: int = 0,
        mcp_plugins: list[dict] | None = None,
    ) -> dict:
        with self._active_turn_lock:
            # Never let a stale turn-start snapshot overwrite a newer live mid-turn policy switch.
            with self._perm_lock:
                if self._policy_version == 0 or (policy_seq > 0 and policy_seq >= self._policy_seq):
                    self._active_policy = str(approval_policy or "ask").lower().strip()
                    if policy_seq > 0:
                        self._policy_seq = policy_seq
                live_policy = self._active_policy
            self._active_workspace = workspace
            self._active_turn_id = None
            self._turn_text_buffer = ""
            self._accepting_prompt_output = False
            ok, err = self.ensure_started(workspace)
            if not ok:
                return {"ok": False, "error": err, "usage": {}}

            self._turn_secrets = []
            acp_sid, serr = self._ensure_session(
                conv_id,
                workspace,
                resume_cli_sid,
                mcp_plugins_override=mcp_plugins,
            )
            if not acp_sid:
                self._turn_secrets = []
                return {"ok": False, "error": serr, "usage": {}}

            # Publish active acp_sid BEFORE _apply_config so mid-turn switches during setup sync immediately.
            self._active_conv_id = conv_id
            self._active_acp_sid = acp_sid
            with self._perm_lock:
                pre_cfg_version = self._policy_version
            self._apply_config(acp_sid, model_id, effort, live_policy)
            with self._perm_lock:
                post_cfg_version = self._policy_version
                post_cfg_policy = self._active_policy
            if post_cfg_version != pre_cfg_version:
                self._sync_acp_mode_for_version(acp_sid, post_cfg_policy, post_cfg_version)
            self._active_turn_id = turn_id or f"turn-{int(time.time() * 1000)}"
            self._turn_text_buffer = ""
            self._active_denied_count = 0
            self._last_denied_info = None
            self._active_thinking_id = None
            self._active_thinking_text = ""
            self._active_thinking_heading = ""
            self._active_thinking_start = 0.0
            self._acp_emitted_thought_this_turn = False
            self._seen_transcript_thoughts.clear()
            self._emitted_images.clear()
            self._emitted_image_hashes.clear()
            self._emitted_image_name_sizes.clear()
            self._saw_generate_image_tool_this_turn = False
            self._turn_started_wall = time.time()
            self._tool_states.clear()
            self._subagent_states.clear()
            self._subagent_by_child_id.clear()
            self._active_usage = {
                "reported": False,
                "reported_context": False,
                "input_tokens": 0,
                "output_tokens": 0,
                "total_tokens": 0,
                "output_chars": 0,
                "context_percent": -1,
                "context_window": 0,
            }

            blocks: list[dict] = []
            text_for_cli = prompt_text
            for att in attachments:
                if not isinstance(att, dict):
                    continue
                gp = str(att.get("proot_path") or att.get("guest_path") or "").strip()
                if not gp or gp.startswith("content://") or not os.path.isfile(gp):
                    continue
                if att.get("is_image") and self.supports_image:
                    img_block = build_image_block(gp, str(att.get("mime_type", "")))
                    if img_block:
                        blocks.append(img_block)
                        continue
                name = str(att.get("display_name") or os.path.basename(gp))
                text_for_cli = f"[Attached file on disk: {gp} ({name})]\n{text_for_cli}"

            blocks.append({"type": "text", "text": text_for_cli})

            tailer = TranscriptTailer(
                session_id=acp_sid,
                emit_thought=lambda txt: self._emit_thought_delta(txt, from_transcript=True),
            )
            tailer.start()
            self.emit({"type": "run_status", "status": "running"})
            current_turn_id = self._active_turn_id or ""
            turn_done_emitted = False
            try:
                self._cancel_event.clear()
                self._accepting_prompt_output = True
                resp, perr = self._rpc_with_activity_timeout(
                    "session/prompt",
                    {"sessionId": acp_sid, "prompt": blocks},
                    idle_timeout=SESSION_PROMPT_IDLE_TIMEOUT_SEC,
                    hard_cap=SESSION_PROMPT_HARD_CAP_SEC,
                )
                self._accepting_prompt_output = False
                # Emit & flush explicit turn_done IMMEDIATELY when session/prompt returns,
                # BEFORE tailer.stop(), image scanning, usage math, or any cleanup.
                quick_stop_reason = ""
                if isinstance(resp, dict) and isinstance(resp.get("result"), dict):
                    quick_stop_reason = str(resp["result"].get("stopReason") or "")
                quick_status = (
                    "stopped"
                    if quick_stop_reason == "cancelled"
                    else ("failed" if (perr or not isinstance(resp, dict)) else "completed")
                )
                self.emit({
                    "type": "turn_done",
                    "turn_id": current_turn_id,
                    "status": quick_status,
                })
                turn_done_emitted = True
            finally:
                self._accepting_prompt_output = False
                if not turn_done_emitted:
                    self.emit({
                        "type": "turn_done",
                        "turn_id": current_turn_id,
                        "status": "failed",
                    })
                tailer.stop()
                self._finalize_active_thinking()
                self._scan_workspace_new_images(workspace)
                self._active_conv_id = None
                self._active_acp_sid = None
                self._active_turn_id = None
                self._turn_text_buffer = ""
                self._turn_secrets = []

            if perr or not isinstance(resp, dict):
                stderr = self.get_stderr_tail()
                msg = f"agy acp prompt failed: {perr or 'empty response'}"
                if stderr:
                    msg += f"\n{stderr}"
                masked_err = self.mask(msg)
                self.emit({"type": "run_status", "status": "failed", "errorMessage": masked_err[:400]})
                return {"ok": False, "error": masked_err, "usage": dict(self._active_usage)}

            result = resp.get("result") or {}
            if isinstance(result, dict):
                tu = result.get("usage")
                if isinstance(tu, dict):
                    self._record_turn_usage(tu)
                stop_reason = str(result.get("stopReason") or "")
            else:
                stop_reason = ""

            out_chars = self._active_usage.get("output_chars", 0)
            if stop_reason == "cancelled":
                self.emit({"type": "run_status", "status": "stopped", "errorMessage": "Cancelled"})
                return {
                    "ok": False,
                    "cancelled": True,
                    "error": "Turn cancelled (or permission denied) before response completed.",
                    "usage": dict(self._active_usage),
                }

            # Zero-API-key official headless `agy --print --print-timeout 120s` fallback
            # when an image-generation request runs on an ACP session that omitted generate_image.
            self._scan_generated_dir_new_images(self._turn_started_wall)
            if (
                is_image_intent
                and not self._emitted_images
                and (not self._acp_advertises_generate_image() or not self._saw_generate_image_tool_this_turn)
            ):
                lower_buf = (self._turn_text_buffer + "\n" + self.get_stderr_tail()).lower()
                quota_or_auth_fail = any(k in lower_buf for k in ("quota", "rate limit", "429", "unauthenticated", "not logged in"))
                if not quota_or_auth_fail:
                    fb_ok, fb_err = self._run_headless_generate_image_fallback(
                        prompt_text=prompt_text,
                        workspace=workspace,
                        model_id=model_id,
                        auth_active=auth_active,
                    )
                    if fb_ok:
                        self.emit({"type": "run_status", "status": "completed"})
                        return {"ok": True, "error": "", "usage": dict(self._active_usage)}
                    if fb_err:
                        honest = self.mask(fb_err)
                        self.emit({"type": "token", "text": f"\n\n{honest}", "turn_id": current_turn_id})
                        self._active_usage["output_chars"] = out_chars + len(honest)
                        self.emit({"type": "run_status", "status": "completed"})
                        return {"ok": True, "error": "", "usage": dict(self._active_usage)}

            if out_chars == 0 and not self._emitted_images:
                if self._active_denied_count > 0:
                    info = self._last_denied_info or {}
                    factual = self.mask(
                        format_permission_denied_message(
                            tool_name=str(info.get("tool") or ""),
                            preview=str(info.get("preview") or ""),
                            reason=str(info.get("reason") or ""),
                            policy=str(info.get("policy") or self._active_policy),
                        )
                    )
                    self.emit({"type": "run_status", "status": "failed", "errorMessage": factual[:300]})
                    return {
                        "ok": False,
                        "error": factual,
                        "usage": dict(self._active_usage),
                    }
                stderr = self.get_stderr_tail()
                msg = "agy acp returned an empty response with no output."
                if stderr:
                    msg += f"\n{stderr}"
                masked_err = self.mask(msg)
                self.emit({"type": "run_status", "status": "failed", "errorMessage": masked_err[:400]})
                return {"ok": False, "error": masked_err, "usage": dict(self._active_usage)}

            self.emit({"type": "run_status", "status": "completed"})
            return {"ok": True, "error": "", "usage": dict(self._active_usage)}

    def shutdown(self) -> None:
        with self._lock:
            self._shutdown_locked()

    def _shutdown_locked(self) -> None:
        import signal as _sig
        proc = self._proc
        self._proc = None
        self.init_result = None
        self._turn_secrets = []
        if proc and proc.poll() is None:
            pgid = None
            own_pgid = os.getpgrp()
            try:
                pgid = os.getpgid(proc.pid)
            except OSError:
                pgid = None
            try:
                if pgid and pgid != own_pgid and pgid > 1:
                    os.killpg(pgid, _sig.SIGTERM)
                else:
                    proc.terminate()
                proc.wait(timeout=1.5)
            except Exception:
                try:
                    if pgid and pgid != own_pgid and pgid > 1:
                        os.killpg(pgid, _sig.SIGKILL)
                    else:
                        proc.kill()
                except Exception:
                    pass
                try:
                    proc.wait(timeout=0.5)
                except Exception:
                    pass


def when_status(raw: str) -> str:
    if raw in ("completed", "done", "succeeded"):
        return "done"
    if raw in ("failed", "error", "denied"):
        return "error"
    if raw in ("cancelled", "stopped"):
        return "stopped"
    return "running"
