#!/usr/bin/env python3
"""Isolated PRoot supervisor for stdio MCP plugins (zero localhost ports).

Modes:
  --probe-runtime   Prints real JSON {node_version, python_version, has_npx, has_uvx}.
  --run             Reads one JSON launch frame from stdin (so secrets never appear in CLI
                    args or disk files), launches the approved stdio binary in its own
                    process group, relays pure newline-delimited JSON-RPC over stdout/stdin,
                    monitors owned PIDs for listening TCP sockets, and tears down the full
                    process group + descendants (SIGTERM -> SIGKILL) on exit/close/violation.
"""

from __future__ import annotations

import json
import os
import select
import shutil
import signal
import subprocess
import sys
import threading
import time

APPROVED_RUNTIMES = {
    "node",
    "python3",
    "npx",
    "uvx",
    "/root/.codegram/runtimes/node24/bin/node",
    "/root/.codegram/runtimes/node24/bin/npx",
    "/root/.codegram/runtimes/uv/uvx",
}
ALLOWED_SCRIPT_ROOTS = (
    "/root/.codegram/plugins/",
    "/root/.codegram/runtimes/",
)
MAX_EXTRACT_BYTES = 400 * 1024 * 1024
FORBIDDEN_ARGS = {
    "--allow-private-ips",
    "--transport=streamable-http",
    "--transport=sse",
    "--sse",
    "--ignore-scripts=false",
}
MAX_STDERR_BYTES = 64 * 1024
PORT_BLOCK_EXIT_CODE = 97
PORT_BLOCK_MARKER = "[CODEGRAM_SUPERVISOR_PORT_BLOCK]"


def _run_version_cmd(cmd: list[str]) -> str:
    try:
        out = subprocess.check_output(cmd, stderr=subprocess.STDOUT, timeout=4.0)
        return out.decode("utf-8", errors="replace").strip().splitlines()[0].strip()
    except Exception:
        return ""


def _find_cached_firebase_js() -> str:
    primary = "/root/.codegram/runtimes/firebase/node_modules/firebase-tools/lib/bin/firebase.js"
    if os.path.isfile(primary):
        return primary
    npx_dir = os.path.expanduser("~/.npm/_npx")
    if os.path.isdir(npx_dir):
        for entry in os.listdir(npx_dir):
            cand = os.path.join(npx_dir, entry, "node_modules", "firebase-tools", "lib", "bin", "firebase.js")
            if os.path.isfile(cand):
                return cand
    return ""


def probe_runtime() -> int:
    node_ver = _run_version_cmd(["node", "-v"]) if shutil.which("node") else ""
    py_ver = _run_version_cmd(["python3", "-V"]) if shutil.which("python3") else ""
    if py_ver.lower().startswith("python "):
        py_ver = py_ver.split(" ", 1)[1].strip()
    iso_node_bin = "/root/.codegram/runtimes/node24/bin/node"
    iso_node_ver = _run_version_cmd([iso_node_bin, "-v"]) if os.path.isfile(iso_node_bin) else ""
    iso_uvx_bin = "/root/.codegram/runtimes/uv/uvx"
    fb_js = _find_cached_firebase_js()
    mem_js = "/root/.codegram/runtimes/memory/node_modules/@modelcontextprotocol/server-memory/dist/index.js"
    payload = {
        "node_version": node_ver,
        "python_version": py_ver,
        "has_npx": shutil.which("npx") is not None,
        "has_uvx": shutil.which("uvx") is not None,
        "isolated_node24_version": iso_node_ver,
        "has_isolated_uvx": os.path.isfile(iso_uvx_bin),
        "has_firebase_cached": bool(fb_js),
        "firebase_cached_js": fb_js,
        "has_memory_cached": os.path.isfile(mem_js),
        "memory_cached_js": mem_js if os.path.isfile(mem_js) else "",
    }
    sys.stdout.write(json.dumps(payload) + "\n")
    sys.stdout.flush()
    return 0


def _validate_launch(command: str, args: list[str], cwd: str) -> tuple[bool, str]:
    cmd = command.strip()
    if cmd not in APPROVED_RUNTIMES:
        return False, f"Disallowed executable '{cmd}'"
    base = os.path.basename(cmd)
    if any("\x00" in a or "\n" in a or "\r" in a for a in args):
        return False, "Control characters in args"
    i = 0
    while i < len(args):
        arg = args[i]
        low = arg.lower().strip()
        if low in FORBIDDEN_ARGS:
            return False, f"Forbidden arg '{arg}'"
        if low in ("--transport", "-t") and i + 1 < len(args):
            if args[i + 1].lower().strip() in ("http", "sse", "streamable-http", "ws", "websocket"):
                return False, f"Blocked transport '{args[i + 1]}'"
        if base == "node" and low in ("-e", "--eval", "-p", "--print", "-r"):
            return False, f"Inline eval flag '{arg}' blocked"
        if base == "python3" and low == "-c":
            return False, "Inline python -c blocked"
        if base == "python3" and low == "-m" and i + 1 < len(args) and args[i + 1].lower() == "http.server":
            return False, "http.server blocked"
        if low == "--port" or low.startswith("--port=") or low == "--listen" or low.startswith("--listen="):
            return False, f"Port listener flag '{arg}' blocked"
        if ".." in arg.replace("\\", "/").split("/"):
            return False, "Path traversal '..' blocked"
        i += 1
    if base in ("node", "python3") and args:
        first_arg = args[0].strip()
        if first_arg.startswith("/"):
            real_entry = os.path.realpath(first_arg)
            if not any(real_entry.startswith(os.path.realpath(root) + os.sep) for root in ALLOWED_SCRIPT_ROOTS):
                return False, f"Script path outside allowed plugin/runtime dirs: {first_arg}"
    if cwd and not os.path.isdir(cwd):
        return False, f"Working directory missing: {cwd}"
    return True, ""


def extract_tar_safely(archive_path: str, dest_dir: str, strip_components: int = 0) -> int:
    """Safely extracts .tar.gz or .tar.xz with path-traversal, symlink, and size guards."""
    import tarfile

    if not os.path.isfile(archive_path):
        sys.stderr.write(f"Archive not found: {archive_path}\n")
        return 2
    dest_abs = os.path.realpath(dest_dir)
    stage_dir = f"{dest_abs}.staging_{os.getpid()}"
    if os.path.exists(stage_dir):
        shutil.rmtree(stage_dir, ignore_errors=True)
    os.makedirs(stage_dir, exist_ok=True)
    stage_real = os.path.realpath(stage_dir)
    total_bytes = 0
    try:
        with tarfile.open(archive_path, "r:*") as tf:
            for member in tf.getmembers():
                raw_name = member.name.replace("\\", "/")
                if raw_name.startswith("/") or ".." in raw_name.split("/") or "\x00" in raw_name:
                    raise ValueError(f"Unsafe archive entry path: {member.name}")
                parts = [p for p in raw_name.split("/") if p and p != "."]
                if len(parts) <= strip_components:
                    continue
                rel = os.path.join(*parts[strip_components:])
                target = os.path.normpath(os.path.join(stage_real, rel))
                if not (target == stage_real or target.startswith(stage_real + os.sep)):
                    raise ValueError(f"Archive entry escapes destination: {member.name}")
                if member.isdev() or member.isfifo() or member.ischr() or member.isblk():
                    raise ValueError(f"Unsupported special archive entry: {member.name}")
                if member.issym() or member.islnk():
                    link_target = member.linkname.replace("\\", "/")
                    if link_target.startswith("/") or ".." in link_target.split("/"):
                        raise ValueError(f"Blocked escaping symlink/hardlink: {member.name} -> {member.linkname}")
                    # Resolve relative to member's parent dir inside stage_real
                    parent_dir = os.path.dirname(target)
                    resolved_link = os.path.normpath(
                        os.path.join(parent_dir if member.issym() else stage_real, link_target)
                    )
                    if not (resolved_link == stage_real or resolved_link.startswith(stage_real + os.sep)):
                        raise ValueError(f"Symlink escapes staging root: {member.name} -> {member.linkname}")
                    os.makedirs(parent_dir, exist_ok=True)
                    if os.path.lexists(target):
                        os.remove(target)
                    if member.issym():
                        os.symlink(link_target, target)
                    else:
                        if os.path.exists(resolved_link):
                            os.link(resolved_link, target)
                    continue
                if member.isdir():
                    os.makedirs(target, exist_ok=True)
                elif member.isfile():
                    total_bytes += int(member.size or 0)
                    if total_bytes > MAX_EXTRACT_BYTES:
                        raise ValueError("Archive exceeds 400 MB safety limit.")
                    os.makedirs(os.path.dirname(target), exist_ok=True)
                    src = tf.extractfile(member)
                    if src is None:
                        continue
                    with src, open(target, "wb") as out:
                        shutil.copyfileobj(src, out, length=65536)
                    mode = (member.mode or 0o644) & 0o755
                    os.chmod(target, mode)
        # Swap atomically into destination
        if os.path.exists(dest_abs):
            shutil.rmtree(dest_abs, ignore_errors=True)
        os.makedirs(os.path.dirname(dest_abs), exist_ok=True)
        os.replace(stage_dir, dest_abs)
        return 0
    except Exception as exc:
        shutil.rmtree(stage_dir, ignore_errors=True)
        sys.stderr.write(f"Safe tar extraction failed: {exc}\n")
        return 3


def _collect_descendants(root_pid: int) -> set[int]:
    """Recursively collects all PIDs descended from root_pid via /proc/*/stat."""
    children_map: dict[int, list[int]] = {}
    try:
        entries = os.listdir("/proc")
    except OSError:
        return {root_pid}
    for name in entries:
        if not name.isdigit():
            continue
        pid = int(name)
        try:
            with open(f"/proc/{pid}/stat", "r", encoding="utf-8", errors="ignore") as f:
                stat = f.read()
            rparen = stat.rfind(")")
            if rparen < 0:
                continue
            rest = stat[rparen + 2 :].split()
            if len(rest) >= 2 and rest[1].isdigit():
                ppid = int(rest[1])
                children_map.setdefault(ppid, []).append(pid)
        except OSError:
            continue
    seen: set[int] = set()
    stack = [root_pid]
    while stack:
        cur = stack.pop()
        if cur in seen:
            continue
        seen.add(cur)
        for ch in children_map.get(cur, ()):
            if ch not in seen:
                stack.append(ch)
    return seen


def _find_listening_ports_for_pids(pids: set[int]) -> list[int]:
    """Checks /proc/<pid>/fd socket inodes against /proc/net/tcp{,6} LISTEN (state 0A)."""
    socket_inodes: set[str] = set()
    for pid in pids:
        fd_dir = f"/proc/{pid}/fd"
        try:
            fds = os.listdir(fd_dir)
        except OSError:
            continue
        for fd in fds:
            try:
                target = os.readlink(f"{fd_dir}/{fd}")
                if target.startswith("socket:[") and target.endswith("]"):
                    socket_inodes.add(target[8:-1])
            except OSError:
                continue
    if not socket_inodes:
        return []
    ports: list[int] = []
    for tbl in ("/proc/net/tcp", "/proc/net/tcp6"):
        try:
            with open(tbl, "r", encoding="utf-8", errors="ignore") as f:
                lines = f.readlines()[1:]
        except OSError:
            continue
        for line in lines:
            cols = line.split()
            if len(cols) < 10:
                continue
            state = cols[3]
            inode = cols[9]
            if state == "0A" and inode in socket_inodes:
                local_addr = cols[1]
                hex_port = local_addr.rsplit(":", 1)[-1]
                try:
                    ports.append(int(hex_port, 16))
                except ValueError:
                    pass
    return sorted(set(ports))


def _terminate_tree(proc: subprocess.Popen, own_pgid: int) -> None:
    """Terminates child process group and any remaining owned descendants safely."""
    descendants = _collect_descendants(proc.pid)
    child_pgid = None
    try:
        child_pgid = os.getpgid(proc.pid)
    except OSError:
        child_pgid = None

    if proc.stdin and not proc.stdin.closed:
        try:
            proc.stdin.close()
        except OSError:
            pass

    if child_pgid and child_pgid != own_pgid and child_pgid > 1:
        try:
            os.killpg(child_pgid, signal.SIGTERM)
        except OSError:
            pass
    for dpid in descendants:
        if dpid > 1 and dpid != os.getpid():
            try:
                os.kill(dpid, signal.SIGTERM)
            except OSError:
                pass

    deadline = time.monotonic() + 1.0
    while time.monotonic() < deadline:
        if proc.poll() is not None:
            break
        time.sleep(0.05)

    survivors = _collect_descendants(proc.pid)
    if child_pgid and child_pgid != own_pgid and child_pgid > 1:
        try:
            os.killpg(child_pgid, signal.SIGKILL)
        except OSError:
            pass
    for dpid in survivors:
        if dpid > 1 and dpid != os.getpid():
            try:
                os.kill(dpid, signal.SIGKILL)
            except OSError:
                pass
    try:
        proc.wait(timeout=0.5)
    except Exception:
        pass


def _read_stdin_line_unbuffered() -> bytes:
    """Reads one newline-terminated launch frame without buffering past the newline.

    Any MCP initialize JSON written immediately after the launch frame must remain
    in the pipe for the stdin relay thread; using Python's buffered sys.stdin.readline()
    can read ahead and drop those bytes.
    """
    buf = bytearray()
    while len(buf) < 1024 * 1024:
        try:
            chunk = os.read(sys.stdin.fileno(), 1)
        except InterruptedError:
            continue
        if not chunk:
            break
        buf += chunk
        if chunk == b"\n":
            break
    return bytes(buf)


def run_supervised() -> int:
    raw_boot = _read_stdin_line_unbuffered().decode("utf-8", errors="replace")
    if not raw_boot:
        sys.stderr.write("Missing launch frame on stdin.\n")
        return 2
    try:
        boot = json.loads(raw_boot)
    except Exception as exc:
        sys.stderr.write(f"Malformed launch frame: {exc}\n")
        return 2

    command = str(boot.get("command") or "").strip()
    args = [str(a) for a in (boot.get("args") or [])]
    cwd = str(boot.get("cwd") or "/root/workspace").strip()
    extra_env = boot.get("env") if isinstance(boot.get("env"), dict) else {}

    ok, reason = _validate_launch(command, args, cwd)
    if not ok:
        sys.stderr.write(f"Blocked unsafe launch: {reason}\n")
        return 3

    home_dir = os.environ.get("HOME") or "/root"
    xdg_cfg = os.environ.get("XDG_CONFIG_HOME") or os.path.join(home_dir, ".config")
    base_path = os.environ.get("PATH", "/usr/local/bin:/usr/bin:/bin")
    child_env = {
        "HOME": home_dir,
        "XDG_CONFIG_HOME": xdg_cfg,
        "PATH": base_path,
        "LANG": os.environ.get("LANG", "C.UTF-8"),
        "TMPDIR": os.environ.get("TMPDIR", "/tmp"),
        "TERM": "dumb",
    }
    for k, v in extra_env.items():
        if isinstance(k, str) and isinstance(v, str) and k and "\x00" not in v:
            child_env[k] = v

    try:
        proc = subprocess.Popen(
            [command, *args],
            cwd=cwd or "/root/workspace",
            env=child_env,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            start_new_session=True,
            bufsize=0,
        )
    except Exception as exc:
        sys.stderr.write(f"Failed to launch '{command}': {exc}\n")
        return 4

    own_pgid = os.getpgrp()
    stop_flag = threading.Event()
    port_violation: list[int] = []
    stderr_written = 0
    stderr_lock = threading.Lock()

    def _handle_sig(_signum, _frame):
        stop_flag.set()

    signal.signal(signal.SIGTERM, _handle_sig)
    signal.signal(signal.SIGINT, _handle_sig)
    signal.signal(signal.SIGHUP, _handle_sig)

    def _pump_stderr():
        nonlocal stderr_written
        try:
            assert proc.stderr is not None
            while not stop_flag.is_set():
                chunk = proc.stderr.read(4096)
                if not chunk:
                    break
                with stderr_lock:
                    if stderr_written < MAX_STDERR_BYTES:
                        take = min(len(chunk), MAX_STDERR_BYTES - stderr_written)
                        sys.stderr.buffer.write(chunk[:take])
                        sys.stderr.buffer.flush()
                        stderr_written += take
        except Exception:
            pass

    def _pump_stdout():
        try:
            assert proc.stdout is not None
            while not stop_flag.is_set():
                line = proc.stdout.readline()
                if not line:
                    break
                sys.stdout.buffer.write(line)
                sys.stdout.buffer.flush()
        except Exception:
            pass
        finally:
            stop_flag.set()

    def _pump_stdin():
        try:
            assert proc.stdin is not None
            while not stop_flag.is_set():
                r, _, _ = select.select([sys.stdin.fileno()], [], [], 0.1)
                if not r:
                    if proc.poll() is not None:
                        break
                    continue
                chunk = os.read(sys.stdin.fileno(), 4096)
                if not chunk:
                    break
                proc.stdin.write(chunk)
                proc.stdin.flush()
        except Exception:
            pass
        finally:
            stop_flag.set()

    def _watch_ports():
        while not stop_flag.is_set() and proc.poll() is None:
            pids = _collect_descendants(proc.pid)
            ports = _find_listening_ports_for_pids(pids)
            if ports:
                port_violation.extend(ports)
                stop_flag.set()
                break
            time.sleep(0.25)

    threads = [
        threading.Thread(target=_pump_stderr, daemon=True),
        threading.Thread(target=_pump_stdout, daemon=True),
        threading.Thread(target=_pump_stdin, daemon=True),
        threading.Thread(target=_watch_ports, daemon=True),
    ]
    for t in threads:
        t.start()

    try:
        while not stop_flag.is_set() and proc.poll() is None:
            time.sleep(0.05)
    finally:
        stop_flag.set()
        _terminate_tree(proc, own_pgid)
        for t in threads:
            t.join(timeout=0.3)

    if port_violation:
        ports_str = ",".join(str(p) for p in sorted(set(port_violation)))
        sys.stderr.write(f"\n{PORT_BLOCK_MARKER} Listening TCP port(s) detected: {ports_str}\n")
        sys.stderr.flush()
        return PORT_BLOCK_EXIT_CODE
    return proc.returncode if proc.returncode is not None else 0


def main() -> int:
    if len(sys.argv) >= 2 and sys.argv[1] == "--probe-runtime":
        return probe_runtime()
    if len(sys.argv) >= 2 and sys.argv[1] == "--run":
        return run_supervised()
    if len(sys.argv) >= 5 and sys.argv[1] == "--extract-tar":
        return extract_tar_safely(sys.argv[2], sys.argv[3], int(sys.argv[4]))
    sys.stderr.write("Usage: plugin_mcp_supervisor.py [--probe-runtime | --run | --extract-tar <archive> <dest> <strip>]\n")
    return 2


if __name__ == "__main__":
    sys.exit(main())
