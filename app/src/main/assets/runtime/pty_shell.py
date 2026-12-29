#!/usr/bin/env python3
"""Direct PTY bridge for CodeGram interactive shell and agent OAuth sessions.

Uses pty.openpty(), TIOCSWINSZ, and select.select() directly over OS stdin/stdout
pipes. Zero TCP ports, zero HTTP servers.
"""

from __future__ import annotations

import argparse
import codecs
import errno
import fcntl
import json
import os
import pty
import select
import shlex
import shutil
import signal
import struct
import sys
import termios
import tty

from codegram_env import apply_shared_env


def emit(payload: dict) -> None:
    sys.stdout.write(json.dumps(payload, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def set_winsize(fd: int, rows: int, cols: int) -> None:
    rows = max(4, min(rows, 500))
    cols = max(10, min(cols, 500))
    winsize = struct.pack("HHHH", rows, cols, 0, 0)
    try:
        fcntl.ioctl(fd, termios.TIOCSWINSZ, winsize)
    except OSError:
        pass


def resolve_shell() -> list[str]:
    candidates = [
        "/bin/bash",
        "/usr/bin/bash",
        shutil.which("bash") or "",
        "/bin/sh",
        "/usr/bin/sh",
        shutil.which("sh") or "",
    ]
    for candidate in candidates:
        if candidate and os.path.isfile(candidate) and os.access(candidate, os.X_OK):
            if os.path.basename(candidate) == "bash":
                return [candidate, "--norc", "--noprofile", "-i"]
            return [candidate, "-i"]
    return ["/bin/sh"]


def _detect_java_and_android_env(env: dict[str, str]) -> None:
    path_parts = [p for p in env.get("PATH", "").split(":") if p]

    def _prepend_path(entry: str) -> None:
        if entry and os.path.isdir(entry) and entry not in path_parts:
            path_parts.insert(0, entry)

    if not env.get("JAVA_HOME"):
        for candidate in (
            "/usr/lib/jvm/java-17-openjdk-arm64",
            "/usr/lib/jvm/default-java",
        ):
            if os.path.isdir(candidate):
                env["JAVA_HOME"] = candidate
                break
        if not env.get("JAVA_HOME") and os.path.isdir("/usr/lib/jvm"):
            try:
                for name in sorted(os.listdir("/usr/lib/jvm")):
                    full = os.path.join("/usr/lib/jvm", name)
                    if os.path.isdir(os.path.join(full, "bin")):
                        env["JAVA_HOME"] = full
                        break
            except OSError:
                pass
    if env.get("JAVA_HOME"):
        _prepend_path(os.path.join(env["JAVA_HOME"], "bin"))

    if not env.get("ANDROID_HOME"):
        for candidate in ("/opt/android-sdk", "/root/android-sdk", "/root/Android/Sdk"):
            if os.path.isdir(candidate):
                env["ANDROID_HOME"] = candidate
                env.setdefault("ANDROID_SDK_ROOT", candidate)
                break
    android_home = env.get("ANDROID_HOME", "")
    if android_home:
        env.setdefault("ANDROID_SDK_ROOT", android_home)
        _prepend_path(os.path.join(android_home, "platform-tools"))
        _prepend_path(os.path.join(android_home, "cmdline-tools", "latest", "bin"))
        bt_dir = os.path.join(android_home, "build-tools")
        if os.path.isdir(bt_dir):
            try:
                for ver in sorted(os.listdir(bt_dir)):
                    _prepend_path(os.path.join(bt_dir, ver))
            except OSError:
                pass

    # Keep /usr/local/bin ahead of /root/.local/bin so CodeGram CLI wrappers win.
    for extra in ("/root/.local/bin", "/usr/local/bin"):
        _prepend_path(extra)
    env["PATH"] = ":".join(path_parts)


def _register_unmapped_android_gids() -> None:
    """Register unmapped Android supplemental GIDs in /etc/group to silence `groups:` warnings."""
    group_path = "/etc/group"
    try:
        gids = set(os.getgroups())
        gids.add(os.getgid())
    except OSError:
        return
    try:
        existing_gids: set[int] = set()
        if os.path.exists(group_path):
            with open(group_path, "r", encoding="utf-8", errors="ignore") as f:
                for line in f:
                    parts = line.strip().split(":")
                    if len(parts) >= 3 and parts[2].isdigit():
                        existing_gids.add(int(parts[2]))
        missing = sorted(g for g in gids if g not in existing_gids and g >= 0)
        if missing:
            with open(group_path, "a", encoding="utf-8") as f:
                for gid in missing:
                    f.write(f"aid_{gid}:x:{gid}:\n")
    except OSError:
        pass


def _write_all(fd: int, data: bytes) -> None:
    """Write every byte to the PTY master fd even when the kernel returns partial writes."""
    view = memoryview(data)
    written = 0
    total = len(data)
    while written < total:
        try:
            n = os.write(fd, view[written:])
            if n <= 0:
                break
            written += n
        except BlockingIOError:
            select.select([], [fd], [], 0.05)
        except OSError as exc:
            if exc.errno in (errno.EAGAIN, errno.EWOULDBLOCK):
                select.select([], [fd], [], 0.05)
                continue
            break


def run_pty(cmd: list[str], cwd: str, cols: int, rows: int, framed: bool) -> int:
    cols = max(10, min(cols or 80, 500))
    rows = max(4, min(rows or 24, 500))
    try:
        os.makedirs(cwd, exist_ok=True)
    except Exception:
        pass
    try:
        _register_unmapped_android_gids()
    except Exception:
        pass
    master_fd, slave_fd = pty.openpty()
    try:
        set_winsize(slave_fd, rows, cols)
    except Exception:
        pass

    env = apply_shared_env(os.environ.copy())
    env.setdefault("TERM", "xterm-256color")
    env.setdefault("COLORTERM", "truecolor")
    env.setdefault("HOME", "/root" if os.path.isdir("/root") else os.getcwd())
    env.setdefault("LANG", "C.UTF-8")
    # Clean OLED cyberpunk prompt: Neon Cyan cwd (~ for HOME and default workspace), Neon Magenta $.
    env["PS1"] = r"\[\033[38;2;34;211;238m\]~\[\033[0m\] \[\033[38;2;232;67;255m\]$\[\033[0m\] "
    env["PROMPT_COMMAND"] = (
        '_cg_d="$PWD"; '
        'case "$_cg_d" in '
        '"$HOME/workspace") _cg_d="~" ;; '
        '"$HOME/workspace/"*) _cg_d="~/${_cg_d#$HOME/workspace/}" ;; '
        '"$HOME") _cg_d="~" ;; '
        '"$HOME/"*) _cg_d="~/${_cg_d#$HOME/}" ;; '
        'esac; '
        r"PS1='\[\033[38;2;34;211;238m\]${_cg_d}\[\033[0m\] \[\033[38;2;232;67;255m\]$\[\033[0m\] '"
    )
    try:
        _detect_java_and_android_env(env)
    except Exception:
        pass

    pid = os.fork()
    if pid == 0:
        try:
            os.close(master_fd)
            os.setsid()
            try:
                fcntl.ioctl(slave_fd, termios.TIOCSCTTY, 0)
            except Exception:
                pass
            os.dup2(slave_fd, 0)
            os.dup2(slave_fd, 1)
            os.dup2(slave_fd, 2)
            if slave_fd > 2:
                os.close(slave_fd)
            try:
                os.chdir(cwd)
            except Exception:
                try:
                    os.chdir(env.get("HOME", "/"))
                except Exception:
                    try:
                        os.chdir("/")
                    except Exception:
                        pass
            os.execvpe(cmd[0], cmd, env)
        except Exception as exc:
            sys.stderr.write(f"pty exec failed: {exc}\n")
            os._exit(127)

    os.close(slave_fd)
    try:
        set_winsize(master_fd, rows, cols)
    except Exception:
        pass

    def _terminate_child(_signum=None, _frame=None) -> None:
        try:
            os.killpg(pid, signal.SIGTERM)
        except OSError:
            return
        # Escalate to SIGKILL if child process group ignores SIGTERM (e.g. vim/top/stuck build).
        import time as _time
        for _ in range(5):
            try:
                wpid, _ = os.waitpid(pid, os.WNOHANG)
                if wpid == pid:
                    return
            except ChildProcessError:
                return
            _time.sleep(0.08)
        try:
            os.killpg(pid, signal.SIGKILL)
        except OSError:
            pass

    signal.signal(signal.SIGTERM, _terminate_child)
    signal.signal(signal.SIGHUP, _terminate_child)

    if framed:
        emit({"type": "ready", "pid": pid})

    stdin_fd = sys.stdin.fileno()
    old_tty = None
    if not framed and os.isatty(stdin_fd):
        old_tty = termios.tcgetattr(stdin_fd)
        tty.setraw(stdin_fd)

    stdin_buf = b""
    decoder = codecs.getincrementaldecoder("utf-8")(errors="replace")
    exit_code = 0
    signaled = False
    child_reaped = False
    child_done = False

    def _reap_child(blocking_budget_sec: float = 0.0) -> None:
        nonlocal exit_code, signaled, child_reaped
        if child_reaped:
            return
        import time as _time
        deadline = _time.monotonic() + max(0.0, blocking_budget_sec)
        while not child_reaped:
            try:
                wpid, status = os.waitpid(pid, os.WNOHANG)
            except ChildProcessError:
                child_reaped = True
                return
            except InterruptedError:
                continue
            if wpid == pid:
                child_reaped = True
                if os.WIFEXITED(status):
                    exit_code = os.WEXITSTATUS(status)
                    signaled = False
                elif os.WIFSIGNALED(status):
                    exit_code = 128 + os.WTERMSIG(status)
                    signaled = True
                return
            if blocking_budget_sec <= 0.0 or _time.monotonic() >= deadline:
                return
            _time.sleep(0.025)

    try:
        while True:
            read_fds = [master_fd]
            if not child_done:
                read_fds.append(stdin_fd)

            try:
                ready, _, _ = select.select(read_fds, [], [], 0.1)
            except (InterruptedError, OSError):
                continue

            if master_fd in ready:
                try:
                    data = os.read(master_fd, 8192)
                except OSError as exc:
                    if exc.errno in (errno.EIO, errno.EBADF):
                        data = b""
                    else:
                        raise
                if not data:
                    break
                if framed:
                    text = decoder.decode(data, final=False)
                    if text:
                        emit({"type": "output", "data": text})
                else:
                    os.write(sys.stdout.fileno(), data)

            if stdin_fd in ready:
                try:
                    chunk = os.read(stdin_fd, 4096)
                except OSError:
                    chunk = b""
                if not chunk:
                    # Parent closed stdin; terminate child session cleanly.
                    _terminate_child()
                    child_done = True
                    continue

                if not framed:
                    try:
                        os.write(master_fd, chunk)
                    except OSError:
                        break
                else:
                    stdin_buf += chunk
                    while b"\n" in stdin_buf:
                        raw_line, stdin_buf = stdin_buf.split(b"\n", 1)
                        line = raw_line.decode("utf-8", errors="replace").strip()
                        if not line:
                            continue
                        try:
                            msg = json.loads(line)
                        except json.JSONDecodeError:
                            # Fallback: treat non-JSON line as raw input
                            try:
                                os.write(master_fd, (line + "\n").encode("utf-8"))
                            except OSError:
                                pass
                            continue
                        mtype = msg.get("type")
                        if mtype == "input":
                            payload = str(msg.get("data", "")).encode("utf-8")
                            if payload:
                                _write_all(master_fd, payload)
                        elif mtype == "resize":
                            set_winsize(
                                master_fd,
                                int(msg.get("rows", rows)),
                                int(msg.get("cols", cols)),
                            )
                            try:
                                os.killpg(pid, signal.SIGWINCH)
                            except OSError:
                                pass
                        elif mtype == "signal":
                            sig = int(msg.get("sig", signal.SIGINT))
                            try:
                                os.killpg(pid, sig)
                            except OSError:
                                pass
                        elif mtype == "close":
                            _terminate_child()
                            child_done = True

            # Non-blocking child status check
            _reap_child(0.0)
            if child_reaped:
                # Drain any remaining buffered PTY output
                while True:
                    try:
                        tail = os.read(master_fd, 8192)
                    except OSError:
                        break
                    if not tail:
                        break
                    if framed:
                        text = decoder.decode(tail, final=False)
                        if text:
                            emit({"type": "output", "data": text})
                    else:
                        os.write(sys.stdout.fileno(), tail)
                break
    finally:
        if old_tty is not None:
            termios.tcsetattr(stdin_fd, termios.TCSADRAIN, old_tty)
        try:
            os.close(master_fd)
        except OSError:
            pass
        # Always reap after master-EOF so we never report a false exit code 0.
        _reap_child(1.0)
        if not child_reaped:
            exit_code = -1
            signaled = True
        if framed:
            tail_text = decoder.decode(b"", final=True)
            if tail_text:
                emit({"type": "output", "data": tail_text})
            emit({"type": "exit", "code": exit_code, "signaled": signaled})

    return exit_code


def main() -> int:
    parser = argparse.ArgumentParser(description="CodeGram direct PTY bridge")
    parser.add_argument("--mode", choices=("shell", "exec"), default="shell")
    parser.add_argument("--cmd", default="")
    parser.add_argument("--cwd", default="/root/workspace")
    parser.add_argument("--cols", type=int, default=80)
    parser.add_argument("--rows", type=int, default=24)
    parser.add_argument("--framed", action="store_true")
    args = parser.parse_args()

    if args.mode == "exec" and args.cmd.strip():
        cmd = ["/bin/bash", "-lc", args.cmd] if os.path.isfile("/bin/bash") else ["/bin/sh", "-c", args.cmd]
    else:
        cmd = resolve_shell()

    return run_pty(cmd, args.cwd, args.cols, args.rows, args.framed)


if __name__ == "__main__":
    sys.exit(main())
