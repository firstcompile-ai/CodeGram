#!/usr/bin/env python3
"""Zero-network NDJSON stdin/stdout agent runner for CodeGram.

Supports:
  - AgyAdapter (Antigravity CLI: `agy`)
  - ClaudeCodeAdapter (Claude Code: `claude`)
  - OpenCodeAdapter (OpenCode: `opencode`)
  - ShadowGit snapshots and 1-tap rollback without polluting user .git
  - SecretMasker redaction before emitting previews or logs
  - PreToolUse approval request/decision over stdin/stdout
  - Detached process-group (-pgid) cancellation
"""

from __future__ import annotations

import json
import os
import queue
import re
import shutil
import signal
import subprocess
import sys
import threading
import time
import uuid

OUTPUT_LOCK = threading.Lock()
ACTIVE_PROCS: dict[str, subprocess.Popen] = {}
ACTIVE_LOCK = threading.Lock()
APPROVAL_WAITERS: dict[str, queue.Queue] = {}
APPROVAL_LOCK = threading.Lock()
SESSION_ALLOWED: set[str] = set()


SECRET_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"sk-ant-[A-Za-z0-9_\-]{12,}"), "[REDACTED]"),
    (re.compile(r"sk-[A-Za-z0-9_\-]{16,}"), "[REDACTED]"),
    (re.compile(r"AIza[0-9A-Za-z_\-]{20,}"), "[REDACTED]"),
    (re.compile(r"gh[pousr]_[A-Za-z0-9]{20,}"), "[REDACTED]"),
    (re.compile(r"(Bearer\s+)[A-Za-z0-9._\-]{16,}"), r"\1[REDACTED]"),
    (
        re.compile(
            r"((?:access_token|refresh_token|api_key|client_secret|authorization_code|code)=)[^&\s'\"]{8,}",
            re.IGNORECASE,
        ),
        r"\1[REDACTED]",
    ),
)


def mask_secrets(text: str) -> str:
    if not text:
        return text
    masked = text
    for pattern, repl in SECRET_PATTERNS:
        masked = pattern.sub(repl, masked)
    return masked


def emit(event: dict) -> None:
    line = json.dumps(event, ensure_ascii=False)
    with OUTPUT_LOCK:
        sys.stdout.write(line + "\n")
        sys.stdout.flush()


def build_agent_env() -> dict[str, str]:
    env = os.environ.copy()
    env.setdefault("HOME", "/root")
    env.setdefault("TERM", "xterm-256color")
    env.setdefault("LANG", "C.UTF-8")
    env.setdefault("NO_COLOR", "1")
    path = env.get("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
    extras = ["/root/.local/bin", "/usr/local/bin", "/root/.opencode/bin"]
    parts = path.split(":")
    for item in reversed(extras):
        if item not in parts:
            parts.insert(0, item)
    env["PATH"] = ":".join(parts)
    return env


def resolve_binary(candidates: list[str]) -> str | None:
    env = build_agent_env()
    for name in candidates:
        found = shutil.which(name, path=env["PATH"])
        if found:
            return found
        if os.path.isfile(name) and os.access(name, os.X_OK):
            return name
    return None


class ShadowGit:
    """Keeps isolated pre-turn snapshots inside <workspace>/.codegram_shadow."""

    def __init__(self, workspace: str) -> None:
        self.workspace = workspace
        self.git_dir = os.path.join(workspace, ".codegram_shadow")
        self.git_bin = resolve_binary(["git"])

    def _run(self, args: list[str]) -> subprocess.CompletedProcess | None:
        if not self.git_bin:
            return None
        env = build_agent_env()
        env["GIT_DIR"] = self.git_dir
        env["GIT_WORK_TREE"] = self.workspace
        try:
            return subprocess.run(
                [self.git_bin] + args,
                cwd=self.workspace,
                env=env,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                timeout=30,
            )
        except Exception:
            return None

    def ensure_repo(self) -> bool:
        if not self.git_bin:
            return False
        os.makedirs(self.workspace, exist_ok=True)
        if not os.path.isdir(self.git_dir):
            res = self._run(["init", "-q"])
            if not res or res.returncode != 0:
                return False
            self._run(["config", "user.name", "CodeGram Shadow"])
            self._run(["config", "user.email", "shadow@codegram.local"])
            self._run(["config", "core.excludesFile", "/dev/null"])
            exclude_path = os.path.join(self.git_dir, "info", "exclude")
            os.makedirs(os.path.dirname(exclude_path), exist_ok=True)
            with open(exclude_path, "w", encoding="utf-8") as fh:
                fh.write(".codegram_shadow/\n.git/\nnode_modules/\nbuild/\n.gradle/\n")
        return True

    def snapshot(self, label: str) -> str | None:
        if not self.ensure_repo():
            return None
        self._run(["add", "-A"])
        self._run(["commit", "--allow-empty", "-q", "-m", f"shadow:{label}"])
        rev = self._run(["rev-parse", "HEAD"])
        if rev and rev.returncode == 0:
            return rev.stdout.strip()
        return None

    def compute_diffs(self, base_ref: str) -> list[dict]:
        if not base_ref or not self.ensure_repo():
            return []
        self._run(["add", "-A"])
        numstat = self._run(["diff", "--cached", "--numstat", base_ref])
        if not numstat or numstat.returncode != 0:
            return []
        diffs: list[dict] = []
        for raw in numstat.stdout.splitlines():
            parts = raw.split("\t")
            if len(parts) < 3:
                continue
            added_s, removed_s, filepath = parts[0], parts[1], parts[2]
            if filepath.startswith(".codegram_shadow"):
                continue
            added = int(added_s) if added_s.isdigit() else 0
            removed = int(removed_s) if removed_s.isdigit() else 0
            hunk_res = self._run(["diff", "--cached", "-U3", base_ref, "--", filepath])
            hunk_text = ""
            if hunk_res and hunk_res.returncode == 0:
                lines = hunk_res.stdout.splitlines()
                kept = [ln for ln in lines if not ln.startswith("diff --git") and not ln.startswith("index ")]
                hunk_text = mask_secrets("\n".join(kept[:120]))
            diffs.append({
                "file": filepath,
                "added": added,
                "removed": removed,
                "hunk": hunk_text,
            })
        return diffs

    def rollback(self, target_ref: str) -> tuple[bool, str]:
        if not target_ref or not self.ensure_repo():
            return False, "ShadowGit reference not available."
        checkout = self._run(["checkout", target_ref, "--", "."])
        if not checkout or checkout.returncode != 0:
            err = checkout.stderr.strip() if checkout else "git checkout failed"
            return False, err
        self._run(["clean", "-fd", "-e", ".codegram_shadow", "-e", ".git"])
        self._run(["reset", "--soft", target_ref])
        return True, f"Restored workspace to snapshot {target_ref[:8]}"


def request_approval(command: str, cwd: str, session_id: str, policy: str) -> str:
    if policy == "auto":
        return "allow_once"
    sig = f"{session_id}::{command.strip().split(' ')[0] if command.strip() else command}"
    if sig in SESSION_ALLOWED or command.strip() in SESSION_ALLOWED:
        return "allow_session"

    req_id = str(uuid.uuid4())
    q: queue.Queue = queue.Queue()
    with APPROVAL_LOCK:
        APPROVAL_WAITERS[req_id] = q

    emit({
        "type": "approval_request",
        "request_id": req_id,
        "command": mask_secrets(command),
        "cwd": cwd,
    })
    try:
        decision = q.get(timeout=300)
    except queue.Empty:
        decision = "deny"
    finally:
        with APPROVAL_LOCK:
            APPROVAL_WAITERS.pop(req_id, None)

    if decision == "allow_session":
        SESSION_ALLOWED.add(command.strip())
    return decision


def kill_process_group(session_id: str) -> bool:
    with ACTIVE_LOCK:
        proc = ACTIVE_PROCS.get(session_id)
    if not proc or proc.poll() is not None:
        return False
    try:
        pgid = os.getpgid(proc.pid)
        os.killpg(pgid, signal.SIGTERM)
        for _ in range(10):
            if proc.poll() is not None:
                return True
            time.sleep(0.1)
        os.killpg(pgid, signal.SIGKILL)
    except OSError:
        return False
    return True


def is_risky_prompt_command(prompt: str) -> str | None:
    lowered = prompt.lower().strip()
    if any(k in lowered for k in ("git push", "rm -rf", "drop table", "publish", "deploy")):
        # Extract concise command preview if present
        match = re.search(r"`([^`]+)`", prompt)
        return match.group(1) if match else prompt.strip()[:120]
    return None


class BaseAdapter:
    agent_id = "base"
    binary_candidates: list[str] = []

    def build_command(self, binary: str, prompt: str, workspace: str) -> list[str]:
        raise NotImplementedError

    def handle_stdout_line(self, line: str, step_tracker: dict) -> None:
        cleaned = mask_secrets(line.rstrip("\n"))
        if cleaned:
            emit({"type": "token", "text": cleaned + "\n"})


class AgyAdapter(BaseAdapter):
    agent_id = "agy"
    binary_candidates = ["agy", "/root/.local/bin/agy"]

    def build_command(self, binary: str, prompt: str, workspace: str) -> list[str]:
        return [binary, "--print", prompt]


class ClaudeCodeAdapter(BaseAdapter):
    agent_id = "claude"
    binary_candidates = ["claude", "/usr/local/bin/claude", "/root/.local/bin/claude"]

    def build_command(self, binary: str, prompt: str, workspace: str) -> list[str]:
        return [binary, "-p", prompt, "--output-format", "stream-json", "--verbose"]

    def handle_stdout_line(self, line: str, step_tracker: dict) -> None:
        raw = line.strip()
        if not raw:
            return
        try:
            obj = json.loads(raw)
        except json.JSONDecodeError:
            emit({"type": "token", "text": mask_secrets(line)})
            return

        etype = obj.get("type", "")
        if etype == "assistant":
            message = obj.get("message", {})
            for part in message.get("content", []):
                ptype = part.get("type")
                if ptype == "text":
                    emit({"type": "token", "text": mask_secrets(part.get("text", ""))})
                elif ptype == "tool_use":
                    tid = str(part.get("id", uuid.uuid4()))
                    name = part.get("name", "tool")
                    inp = part.get("input", {})
                    detail = inp.get("file_path") or inp.get("command") or inp.get("pattern") or ""
                    label = f"{name} {detail}".strip()[:90]
                    step_tracker[tid] = time.monotonic()
                    emit({
                        "type": "tool_step",
                        "id": tid,
                        "label": mask_secrets(label),
                        "status": "running",
                    })
        elif etype == "user":
            message = obj.get("message", {})
            for part in message.get("content", []):
                if part.get("type") == "tool_result":
                    tid = str(part.get("tool_use_id", ""))
                    started = step_tracker.pop(tid, None)
                    duration_ms = int((time.monotonic() - started) * 1000) if started else 0
                    is_err = bool(part.get("is_error", False))
                    emit({
                        "type": "tool_step",
                        "id": tid or str(uuid.uuid4()),
                        "label": "Completed tool action",
                        "status": "error" if is_err else "done",
                        "duration_ms": duration_ms,
                        "exit_code": 1 if is_err else 0,
                    })
        elif etype == "result":
            result_text = obj.get("result")
            if isinstance(result_text, str) and result_text:
                emit({"type": "token", "text": "\n" + mask_secrets(result_text)})


class OpenCodeAdapter(BaseAdapter):
    agent_id = "opencode"
    binary_candidates = ["opencode", "/root/.opencode/bin/opencode", "/root/.local/bin/opencode"]

    def build_command(self, binary: str, prompt: str, workspace: str) -> list[str]:
        return [binary, "run", "--format", "json", prompt]

    def handle_stdout_line(self, line: str, step_tracker: dict) -> None:
        raw = line.strip()
        if not raw:
            return
        try:
            obj = json.loads(raw)
        except json.JSONDecodeError:
            emit({"type": "token", "text": mask_secrets(line)})
            return
        etype = obj.get("type", "")
        if etype in ("text", "assistant", "message"):
            text = obj.get("text") or obj.get("content") or ""
            if isinstance(text, str) and text:
                emit({"type": "token", "text": mask_secrets(text)})
        elif etype in ("tool", "tool_call", "tool_use"):
            tid = str(obj.get("id", uuid.uuid4()))
            label = str(obj.get("title") or obj.get("name") or "Running tool")
            status = str(obj.get("status", "running"))
            emit({
                "type": "tool_step",
                "id": tid,
                "label": mask_secrets(label),
                "status": status if status in ("running", "done", "error") else "running",
            })


ADAPTERS: dict[str, BaseAdapter] = {
    "agy": AgyAdapter(),
    "claude": ClaudeCodeAdapter(),
    "opencode": OpenCodeAdapter(),
}


def execute_chat(msg: dict) -> None:
    session_id = str(msg.get("session_id", "default"))
    agent_id = str(msg.get("agent_id", "agy"))
    workspace = str(msg.get("workspace", "/root/workspace"))
    prompt = str(msg.get("prompt", ""))
    approval_policy = str(msg.get("approval_policy", "ask"))
    turn_id = str(msg.get("turn_id", uuid.uuid4()))

    os.makedirs(workspace, exist_ok=True)
    adapter = ADAPTERS.get(agent_id)
    if not adapter:
        emit({"type": "error", "message": f"Unsupported agent: {agent_id}"})
        return

    binary = resolve_binary(adapter.binary_candidates)
    if not binary:
        emit({
            "type": "error",
            "message": f"Agent binary '{agent_id}' is not installed in the Linux runtime.",
        })
        return

    risky = is_risky_prompt_command(prompt)
    if risky and approval_policy == "ask":
        decision = request_approval(risky, workspace, session_id, approval_policy)
        if decision == "deny":
            emit({"type": "error", "message": "Command execution denied by user."})
            return

    shadow = ShadowGit(workspace)
    base_ref = shadow.snapshot(turn_id)

    start_step_id = f"run-{turn_id[:8]}"
    started_at = time.monotonic()
    emit({
        "type": "tool_step",
        "id": start_step_id,
        "label": f"Running {agent_id} in {os.path.basename(workspace) or 'workspace'}",
        "status": "running",
    })

    cmd = adapter.build_command(binary, prompt, workspace)
    env = build_agent_env()
    step_tracker: dict[str, float] = {}

    try:
        proc = subprocess.Popen(
            cmd,
            cwd=workspace,
            env=env,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            bufsize=1,
            start_new_session=True,
        )
    except Exception as exc:
        emit({"type": "error", "message": mask_secrets(f"Failed to launch {agent_id}: {exc}")})
        return

    with ACTIVE_LOCK:
        ACTIVE_PROCS[session_id] = proc

    stderr_chunks: list[str] = []

    def _drain_stderr() -> None:
        if not proc.stderr:
            return
        for err_line in proc.stderr:
            stderr_chunks.append(mask_secrets(err_line))

    stderr_thread = threading.Thread(target=_drain_stderr, daemon=True)
    stderr_thread.start()

    try:
        if proc.stdout:
            for line in proc.stdout:
                adapter.handle_stdout_line(line, step_tracker)
        rc = proc.wait()
    finally:
        with ACTIVE_LOCK:
            ACTIVE_PROCS.pop(session_id, None)
        stderr_thread.join(timeout=2)

    elapsed_ms = int((time.monotonic() - started_at) * 1000)
    emit({
        "type": "tool_step",
        "id": start_step_id,
        "label": f"Completed {agent_id}",
        "status": "done" if rc == 0 else "error",
        "duration_ms": elapsed_ms,
        "exit_code": rc,
    })

    if base_ref:
        diffs = shadow.compute_diffs(base_ref)
        for diff in diffs:
            emit({"type": "diff", **diff})

    if rc != 0:
        err_text = "".join(stderr_chunks).strip()
        if err_text:
            emit({"type": "token", "text": "\n" + err_text + "\n"})
        emit({"type": "error", "message": f"{agent_id} exited with code {rc}."})
        return

    emit({
        "type": "done",
        "turn_id": turn_id,
        "shadow_git_ref": base_ref or "",
    })


def main() -> int:
    emit({"type": "ready"})
    for raw_line in sys.stdin:
        line = raw_line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError as exc:
            emit({"type": "error", "message": f"Invalid NDJSON command: {exc}"})
            continue

        mtype = msg.get("type")
        if mtype == "chat":
            t = threading.Thread(target=execute_chat, args=(msg,), daemon=True)
            t.start()
        elif mtype == "approval_decision":
            req_id = str(msg.get("request_id", ""))
            decision = str(msg.get("decision", "deny"))
            with APPROVAL_LOCK:
                waiter = APPROVAL_WAITERS.get(req_id)
            if waiter:
                waiter.put(decision)
        elif mtype == "stop":
            sid = str(msg.get("session_id", "default"))
            killed = kill_process_group(sid)
            emit({"type": "stopped", "session_id": sid, "killed": killed})
        elif mtype == "undo":
            workspace = str(msg.get("workspace", "/root/workspace"))
            turn_ref = str(msg.get("shadow_git_ref") or msg.get("turn_id") or "")
            shadow = ShadowGit(workspace)
            ok, detail = shadow.rollback(turn_ref)
            emit({"type": "undo_result", "ok": ok, "message": detail})
        elif mtype == "ping":
            emit({"type": "pong"})
        elif mtype == "shutdown":
            with ACTIVE_LOCK:
                sids = list(ACTIVE_PROCS.keys())
            for sid in sids:
                kill_process_group(sid)
            break
    return 0


if __name__ == "__main__":
    sys.exit(main())
