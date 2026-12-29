#!/usr/bin/env python3
"""Shared guest environment for CodeGram Terminal, agy, and MCP stdio processes.

Mirrors com.codegram.android.runtime.RuntimeEnvironment so every entry point sees
the same HOME, XDG dirs, PATH, npm cache/prefix, and uv/pip cache paths.
"""

from __future__ import annotations

from typing import Mapping

GUEST_HOME = "/root"
GUEST_XDG_CONFIG_HOME = "/root/.config"
GUEST_XDG_CACHE_HOME = "/root/.cache"
GUEST_XDG_DATA_HOME = "/root/.local/share"
GUEST_NPM_CACHE = "/root/.npm"
GUEST_NPM_PREFIX = "/usr/local"
GUEST_UV_CACHE_DIR = "/root/.cache/uv"
GUEST_PIP_CACHE_DIR = "/root/.cache/pip"
GUEST_UV_TOOL_BIN_DIR = "/usr/local/bin"
GUEST_PIPX_BIN_DIR = "/usr/local/bin"
GUEST_LOCAL_BIN = "/root/.local/bin"
GUEST_USR_LOCAL_BIN = "/usr/local/bin"
GUEST_PATH = (
    f"{GUEST_USR_LOCAL_BIN}:{GUEST_LOCAL_BIN}:/usr/local/sbin:/usr/sbin:/usr/bin:/sbin:/bin"
)

SHARED_GUEST_ENV: dict[str, str] = {
    "HOME": GUEST_HOME,
    "XDG_CONFIG_HOME": GUEST_XDG_CONFIG_HOME,
    "XDG_CACHE_HOME": GUEST_XDG_CACHE_HOME,
    "XDG_DATA_HOME": GUEST_XDG_DATA_HOME,
    "npm_config_cache": GUEST_NPM_CACHE,
    "NPM_CONFIG_CACHE": GUEST_NPM_CACHE,
    "npm_config_prefix": GUEST_NPM_PREFIX,
    "NPM_CONFIG_PREFIX": GUEST_NPM_PREFIX,
    "UV_CACHE_DIR": GUEST_UV_CACHE_DIR,
    "PIP_CACHE_DIR": GUEST_PIP_CACHE_DIR,
    "UV_TOOL_BIN_DIR": GUEST_UV_TOOL_BIN_DIR,
    "PIPX_BIN_DIR": GUEST_PIPX_BIN_DIR,
    "PATH": GUEST_PATH,
}

SHARED_ENV_KEYS = frozenset(SHARED_GUEST_ENV.keys())


def apply_shared_env(env: Mapping[str, str] | None = None, force: bool = True) -> dict[str, str]:
    """Returns a copy of env with CodeGram's shared guest environment applied.

    PATH is preserved when it already contains toolchain entries (Java/Android SDK),
    but /usr/local/bin and /root/.local/bin are guaranteed to be present.
    """
    out = dict(env or {})
    for key, value in SHARED_GUEST_ENV.items():
        if key == "PATH":
            continue
        if force or not out.get(key):
            out[key] = value

    path = out.get("PATH") or GUEST_PATH
    parts = [p for p in path.split(":") if p]
    for required in (GUEST_LOCAL_BIN, GUEST_USR_LOCAL_BIN):
        if required not in parts:
            parts.insert(0, required)
    # Keep /usr/local/bin ahead of /root/.local/bin when both are present.
    if GUEST_USR_LOCAL_BIN in parts and GUEST_LOCAL_BIN in parts:
        if parts.index(GUEST_LOCAL_BIN) < parts.index(GUEST_USR_LOCAL_BIN):
            parts.remove(GUEST_USR_LOCAL_BIN)
            parts.insert(parts.index(GUEST_LOCAL_BIN), GUEST_USR_LOCAL_BIN)
    out["PATH"] = ":".join(parts)
    return out


def shared_env_for_mcp(base_env: Mapping[str, str] | None = None) -> dict[str, str]:
    """Shared env map for MCP server launch payloads (keeps live PATH)."""
    out = dict(SHARED_GUEST_ENV)
    if base_env and base_env.get("PATH"):
        out["PATH"] = str(base_env["PATH"])
    return out
