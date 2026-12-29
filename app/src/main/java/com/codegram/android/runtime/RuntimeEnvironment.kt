package com.codegram.android.runtime

/**
 * Single source of truth for the shared guest environment used by:
 *  - interactive Terminal PTYs
 *  - agy / agent stdio turns
 *  - stdio MCP plugin processes
 *  - preset installers and runtime CLI wrappers
 *
 * Keeping HOME, XDG dirs, PATH and package-manager cache/prefix paths identical
 * everywhere means a CLI installed or authenticated in one place is immediately
 * visible and already signed in everywhere else.
 */
object RuntimeEnvironment {
    const val GUEST_HOME = "/root"
    const val GUEST_XDG_CONFIG_HOME = "/root/.config"
    const val GUEST_XDG_CACHE_HOME = "/root/.cache"
    const val GUEST_XDG_DATA_HOME = "/root/.local/share"
    const val GUEST_NPM_CACHE = "/root/.npm"
    const val GUEST_NPM_PREFIX = "/usr/local"
    const val GUEST_UV_CACHE_DIR = "/root/.cache/uv"
    const val GUEST_PIP_CACHE_DIR = "/root/.cache/pip"
    const val GUEST_UV_TOOL_BIN_DIR = "/usr/local/bin"
    const val GUEST_PIPX_BIN_DIR = "/usr/local/bin"
    const val GUEST_LOCAL_BIN = "/root/.local/bin"
    const val GUEST_USR_LOCAL_BIN = "/usr/local/bin"
    const val GUEST_PATH =
        "$GUEST_USR_LOCAL_BIN:$GUEST_LOCAL_BIN:/usr/local/sbin:/usr/sbin:/usr/bin:/sbin:/bin"

    val SHARED_GUEST_ENV: Map<String, String> = linkedMapOf(
        "HOME" to GUEST_HOME,
        "XDG_CONFIG_HOME" to GUEST_XDG_CONFIG_HOME,
        "XDG_CACHE_HOME" to GUEST_XDG_CACHE_HOME,
        "XDG_DATA_HOME" to GUEST_XDG_DATA_HOME,
        "npm_config_cache" to GUEST_NPM_CACHE,
        "NPM_CONFIG_CACHE" to GUEST_NPM_CACHE,
        "npm_config_prefix" to GUEST_NPM_PREFIX,
        "NPM_CONFIG_PREFIX" to GUEST_NPM_PREFIX,
        "UV_CACHE_DIR" to GUEST_UV_CACHE_DIR,
        "PIP_CACHE_DIR" to GUEST_PIP_CACHE_DIR,
        "UV_TOOL_BIN_DIR" to GUEST_UV_TOOL_BIN_DIR,
        "PIPX_BIN_DIR" to GUEST_PIPX_BIN_DIR,
        "PATH" to GUEST_PATH
    )

    fun sharedGuestEnv(): Map<String, String> = SHARED_GUEST_ENV
}
