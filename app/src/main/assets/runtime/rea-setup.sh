#!/usr/bin/env bash
# Idempotent on-demand modular Reverse Engineering Assistant (REA) installer for CodeGram PRoot Linux.
# Installed at /usr/local/bin/rea-setup.sh (NEVER run during onboarding; 0 MB until user taps Install).
# Authorized use only: debugging, analyzing, and learning from your own APKs and binaries.
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive
export APT_LISTCHANGES_FRONTEND=none
export NEEDRESTART_MODE=a
export LANG=C.UTF-8

REA_ROOT="/opt/codegram-rea"
SDK_ROOT="${ANDROID_HOME:-/opt/android-sdk}"
APT_FLAGS="-o APT::Sandbox::User=root -o Acquire::ForceIPv4=true -o Acquire::Languages=none -o Acquire::Retries=3 -o Acquire::http::Timeout=25 -o Acquire::https::Timeout=25 -o APT::Install-Recommends=false -o APT::Install-Suggests=false -o Dpkg::Use-Pty=0 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold -o Dpkg::Options::=--force-unsafe-io"

apt_install_pkgs() {
  local pkgs=("$@")
  [ "${#pkgs[@]}" -gt 0 ] || return 0
  rm -f /var/lib/dpkg/lock* /var/lib/apt/lists/lock /var/cache/apt/archives/lock || true
  dpkg --configure -a --force-confdef --force-confold --force-unsafe-io || true
  apt-get $APT_FLAGS update -qq
  apt-get $APT_FLAGS install -y --no-install-recommends "${pkgs[@]}"
  apt-get clean || true
  rm -rf /var/cache/apt/archives/*.deb /var/lib/apt/lists/* || true
}

is_arm64_runnable_aapt2() {
  local bin="$1"
  [ -n "$bin" ] && [ -x "$bin" ] || return 1
  if command -v file >/dev/null 2>&1; then
    local fdesc
    fdesc="$(file "$bin" 2>/dev/null || true)"
    case "$fdesc" in
      *x86-64*|*x86_64*|*Intel\ 80386*) return 1 ;;
    esac
  fi
  "$bin" version >/dev/null 2>&1 || "$bin" --help >/dev/null 2>&1
}

find_arm64_aapt2() {
  for cand in /usr/bin/aapt2 /usr/local/bin/aapt2; do
    if is_arm64_runnable_aapt2 "$cand"; then
      echo "$cand"
      return 0
    fi
  done
  if [ -d "$SDK_ROOT/build-tools" ]; then
    for cand in "$SDK_ROOT"/build-tools/*/aapt2; do
      if is_arm64_runnable_aapt2 "$cand"; then
        echo "$cand"
        return 0
      fi
    done
  fi
  return 1
}

find_dexdump() {
  if command -v dexdump >/dev/null 2>&1; then
    command -v dexdump
    return 0
  fi
  if [ -d "$SDK_ROOT/build-tools" ]; then
    for cand in "$SDK_ROOT"/build-tools/*/dexdump; do
      if [ -x "$cand" ]; then
        echo "$cand"
        return 0
      fi
    done
  fi
  return 1
}

find_apktool_jar() {
  for jar in "$REA_ROOT"/apktool/apktool*.jar /usr/share/apktool/apktool*.jar; do
    if [ -f "$jar" ]; then
      echo "$jar"
      return 0
    fi
  done
  return 1
}

install_apk_core() {
  echo "[rea] Installing apk_core (jadx, apktool, ARM64 aapt2, dexdump)..."
  mkdir -p "$REA_ROOT/jadx" "$REA_ROOT/apktool" /usr/local/bin
  local missing=()
  command -v java >/dev/null 2>&1 || missing+=(openjdk-17-jdk-headless)
  command -v curl >/dev/null 2>&1 || missing+=(curl)
  command -v unzip >/dev/null 2>&1 || missing+=(unzip)
  command -v python3 >/dev/null 2>&1 || missing+=(python3)
  find_arm64_aapt2 >/dev/null 2>&1 || missing+=(aapt2)
  find_dexdump >/dev/null 2>&1 || missing+=(dexdump)
  if [ "${#missing[@]}" -gt 0 ]; then
    apt_install_pkgs "${missing[@]}" || apt_install_pkgs openjdk-17-jdk-headless curl unzip python3 aapt2
  fi

  # Install jadx dynamically from official latest GitHub release (no hardcoded patch version).
  if ! command -v jadx >/dev/null 2>&1 || ! jadx --version >/dev/null 2>&1; then
    local jadx_url
    jadx_url="$(curl -fsSL "https://api.github.com/repos/skylot/jadx/releases/latest" | python3 -c 'import sys,json; d=json.load(sys.stdin); print(next((a["browser_download_url"] for a in d.get("assets",[]) if a.get("name","").startswith("jadx-") and a.get("name","").endswith(".zip")), ""))' 2>/dev/null || true)"
    if [ -z "$jadx_url" ]; then
      echo "[rea] Failed to resolve latest jadx release URL." >&2
      return 1
    fi
    rm -rf "$REA_ROOT/jadx"
    mkdir -p "$REA_ROOT/jadx"
    curl -fsSL "$jadx_url" -o /tmp/codegram-jadx.zip
    unzip -q -o /tmp/codegram-jadx.zip -d "$REA_ROOT/jadx"
    rm -f /tmp/codegram-jadx.zip
    local jadx_bin
    jadx_bin="$(find "$REA_ROOT/jadx" -maxdepth 3 -type f -path '*/bin/jadx' | head -n 1 || true)"
    if [ -z "$jadx_bin" ]; then
      echo "[rea] jadx binary missing after extraction." >&2
      return 1
    fi
    chmod +x "$jadx_bin"
    ln -sf "$jadx_bin" /usr/local/bin/jadx
  fi

  # Install apktool via official latest release JAR + wrapper (fallback apt package).
  if ! command -v apktool >/dev/null 2>&1 || ! apktool --version >/dev/null 2>&1; then
    local apktool_url
    apktool_url="$(curl -fsSL "https://api.github.com/repos/iBotPeaches/Apktool/releases/latest" | python3 -c 'import sys,json; d=json.load(sys.stdin); print(next((a["browser_download_url"] for a in d.get("assets",[]) if a.get("name","").startswith("apktool_") and a.get("name","").endswith(".jar")), ""))' 2>/dev/null || true)"
    if [ -n "$apktool_url" ]; then
      rm -f "$REA_ROOT"/apktool/apktool*.jar
      local jar_name
      jar_name="$(basename "$apktool_url")"
      curl -fsSL "$apktool_url" -o "$REA_ROOT/apktool/$jar_name"
      cat > /usr/local/bin/apktool <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
JAR=""
for cand in /opt/codegram-rea/apktool/apktool*.jar; do
  if [ -f "$cand" ]; then
    JAR="$cand"
    break
  fi
done
if [ -z "$JAR" ]; then
  echo "apktool jar not found under /opt/codegram-rea/apktool/" >&2
  exit 1
fi
exec java -Xmx512m -jar "$JAR" "$@"
EOF
      chmod +x /usr/local/bin/apktool
    else
      apt_install_pkgs apktool
    fi
  fi

  verify_group apk_core
}

install_cross_platform() {
  echo "[rea] Installing cross_platform (React Native / Flutter inspection scripts)..."
  mkdir -p "$REA_ROOT/cross_platform" /usr/local/bin
  command -v python3 >/dev/null 2>&1 || apt_install_pkgs python3

  cat > /usr/local/bin/codegram-rea-rn-inspect <<'EOF'
#!/usr/bin/env python3
import re
import sys
import zipfile

if len(sys.argv) > 1 and sys.argv[1] in ("--version", "-v"):
    print("codegram-rea-rn-inspect 1.0")
    sys.exit(0)
if len(sys.argv) < 2:
    print("Usage: codegram-rea-rn-inspect <apk-or-bundle-path>", file=sys.stderr)
    sys.exit(2)

path = sys.argv[1]
HERMES_MAGIC = b"\xc6\x1f\xbc\x03\xc1\x03\x19\x1f"

def inspect_bytes(label, data):
    is_hermes = data.startswith(HERMES_MAGIC)
    urls = sorted(set(re.findall(rb"https?://[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]{4,120}", data)))
    print(f"Bundle: {label} ({len(data)} bytes) | Hermes: {'yes' if is_hermes else 'no'}")
    print(f"URLs found: {len(urls)}")
    for u in urls[:30]:
        print("  " + u.decode("ascii", errors="ignore"))

if zipfile.is_zipfile(path):
    with zipfile.ZipFile(path, "r") as zf:
        matches = [n for n in zf.namelist() if n.endswith("index.android.bundle") or n.endswith(".jsbundle") or "react_native" in n.lower()]
        print(f"RN entries: {len(matches)}")
        for name in matches[:10]:
            inspect_bytes(name, zf.read(name))
        if not matches:
            print("No React Native bundle entries found.")
else:
    with open(path, "rb") as fh:
        inspect_bytes(path, fh.read())
EOF
  chmod +x /usr/local/bin/codegram-rea-rn-inspect

  cat > /usr/local/bin/codegram-rea-flutter-inspect <<'EOF'
#!/usr/bin/env python3
import re
import sys
import zipfile

if len(sys.argv) > 1 and sys.argv[1] in ("--version", "-v"):
    print("codegram-rea-flutter-inspect 1.0")
    sys.exit(0)
if len(sys.argv) < 2:
    print("Usage: codegram-rea-flutter-inspect <apk-path>", file=sys.stderr)
    sys.exit(2)

path = sys.argv[1]
if not zipfile.is_zipfile(path):
    print("Input is not a valid APK/ZIP archive.", file=sys.stderr)
    sys.exit(1)

with zipfile.ZipFile(path, "r") as zf:
    names = zf.namelist()
    libs = sorted([n for n in names if n.endswith(("libapp.so", "libflutter.so"))])
    assets = sorted([n for n in names if "flutter_assets/" in n])
    print(f"Flutter libs: {len(libs)}")
    for lib in libs:
        info = zf.getinfo(lib)
        print(f"  {lib} ({info.file_size} bytes)")
    print(f"Flutter assets: {len(assets)}")
    for a in assets[:30]:
        print(f"  {a}")
    for lib in libs:
        if lib.endswith("libapp.so"):
            data = zf.read(lib)
            dart_ver = re.search(rb"([23]\.\d+\.\d+\s+\(stable\))", data)
            if dart_ver:
                print("Dart SDK marker: " + dart_ver.group(1).decode("ascii", errors="ignore"))
            urls = sorted(set(re.findall(rb"https?://[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]{4,120}", data)))
            print(f"libapp.so URLs: {len(urls)}")
            for u in urls[:25]:
                print("  " + u.decode("ascii", errors="ignore"))
            break
EOF
  chmod +x /usr/local/bin/codegram-rea-flutter-inspect

  cat > /usr/local/bin/codegram-rea-strings-scan <<'EOF'
#!/usr/bin/env python3
import re
import sys

if len(sys.argv) > 1 and sys.argv[1] in ("--version", "-v"):
    print("codegram-rea-strings-scan 1.0")
    sys.exit(0)
if len(sys.argv) < 2:
    print("Usage: codegram-rea-strings-scan <file-path>", file=sys.stderr)
    sys.exit(2)

with open(sys.argv[1], "rb") as fh:
    data = fh.read()
urls = sorted(set(re.findall(rb"https?://[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]{4,140}", data)))
routes = sorted(set(re.findall(rb"/api/[A-Za-z0-9_./-]{2,80}", data)))
print(f"URLs ({len(urls)}):")
for u in urls[:40]:
    print("  " + u.decode("ascii", errors="ignore"))
print(f"API routes ({len(routes)}):")
for r in routes[:40]:
    print("  " + r.decode("ascii", errors="ignore"))
EOF
  chmod +x /usr/local/bin/codegram-rea-strings-scan

  verify_group cross_platform
}

install_native_bin() {
  echo "[rea] Installing native_bin (binutils: readelf, objdump, nm, strings)..."
  apt_install_pkgs binutils
  verify_group native_bin
}

verify_group() {
  local group="$1"
  case "$group" in
    apk_core)
      local jadx_ok=0 apktool_ok=0 aapt2_ok=0 dex_ok=0
      local jadx_ver="" apktool_ver="" aapt2_path="" dex_path=""
      if command -v jadx >/dev/null 2>&1; then
        jadx_ver="$(jadx --version 2>/dev/null | head -n 1 || true)"
        [ -n "$jadx_ver" ] && jadx_ok=1
      fi
      if command -v apktool >/dev/null 2>&1; then
        apktool_ver="$(apktool --version 2>/dev/null | head -n 1 || true)"
        [ -n "$apktool_ver" ] && apktool_ok=1
      fi
      if aapt2_path="$(find_arm64_aapt2 2>/dev/null)"; then
        aapt2_ok=1
      fi
      if dex_path="$(find_dexdump 2>/dev/null)"; then
        dex_ok=1
      fi
      if [ "$jadx_ok" -eq 1 ] && [ "$apktool_ok" -eq 1 ] && [ "$aapt2_ok" -eq 1 ]; then
        local details="jadx=$jadx_ver, apktool=$apktool_ver, aapt2=$aapt2_path"
        if [ "$dex_ok" -eq 1 ]; then
          details="$details, dexdump=$dex_path"
        fi
        echo "REA_GROUP:apk_core|INSTALLED|jadx ${jadx_ver} / apktool ${apktool_ver}|$details"
        return 0
      else
        local missing=""
        [ "$jadx_ok" -eq 0 ] && missing="${missing}jadx "
        [ "$apktool_ok" -eq 0 ] && missing="${missing}apktool "
        [ "$aapt2_ok" -eq 0 ] && missing="${missing}arm64-aapt2 "
        echo "REA_GROUP:apk_core|NOT_INSTALLED||Missing: ${missing% }"
        return 1
      fi
      ;;
    cross_platform)
      local rn_ver="" fl_ver=""
      if [ -x /usr/local/bin/codegram-rea-rn-inspect ] && [ -x /usr/local/bin/codegram-rea-flutter-inspect ] && [ -x /usr/local/bin/codegram-rea-strings-scan ]; then
        rn_ver="$(/usr/local/bin/codegram-rea-rn-inspect --version 2>/dev/null | head -n 1 || true)"
        fl_ver="$(/usr/local/bin/codegram-rea-flutter-inspect --version 2>/dev/null | head -n 1 || true)"
        if [ -n "$rn_ver" ] && [ -n "$fl_ver" ]; then
          echo "REA_GROUP:cross_platform|INSTALLED|${rn_ver}|rn-inspect, flutter-inspect, strings-scan ready"
          return 0
        fi
      fi
      echo "REA_GROUP:cross_platform|NOT_INSTALLED||Helpers not installed"
      return 1
      ;;
    native_bin)
      if command -v readelf >/dev/null 2>&1 && command -v objdump >/dev/null 2>&1 && command -v nm >/dev/null 2>&1 && command -v strings >/dev/null 2>&1; then
        local ver
        ver="$(readelf --version 2>/dev/null | head -n 1 || true)"
        echo "REA_GROUP:native_bin|INSTALLED|${ver:-binutils}|readelf, objdump, nm, strings ready"
        return 0
      fi
      echo "REA_GROUP:native_bin|NOT_INSTALLED||binutils not installed"
      return 1
      ;;
    *)
      echo "Unknown REA group: $group" >&2
      return 2
      ;;
  esac
}

remove_group() {
  local group="$1"
  case "$group" in
    apk_core)
      rm -rf "$REA_ROOT/jadx" "$REA_ROOT/apktool" /usr/local/bin/jadx /usr/local/bin/apktool
      echo "REA_GROUP:apk_core|NOT_INSTALLED||Removed jadx and apktool"
      ;;
    cross_platform)
      rm -rf "$REA_ROOT/cross_platform" /usr/local/bin/codegram-rea-rn-inspect /usr/local/bin/codegram-rea-flutter-inspect /usr/local/bin/codegram-rea-strings-scan
      echo "REA_GROUP:cross_platform|NOT_INSTALLED||Removed RN/Flutter inspection helpers"
      ;;
    native_bin)
      if dpkg -s binutils >/dev/null 2>&1; then
        apt-get $APT_FLAGS remove -y binutils || true
        apt-get $APT_FLAGS autoremove -y || true
      fi
      echo "REA_GROUP:native_bin|NOT_INSTALLED||Removed binutils"
      ;;
    *)
      echo "Unknown REA group: $group" >&2
      return 2
      ;;
  esac
}

ACTION="${1:-status}"
GROUP="${2:-}"

case "$ACTION" in
  status)
    verify_group apk_core || true
    verify_group cross_platform || true
    verify_group native_bin || true
    ;;
  verify)
    verify_group "$GROUP"
    ;;
  install)
    case "$GROUP" in
      apk_core) install_apk_core ;;
      cross_platform) install_cross_platform ;;
      native_bin) install_native_bin ;;
      *) echo "Unknown REA group: $GROUP" >&2; exit 2 ;;
    esac
    ;;
  remove)
    remove_group "$GROUP"
    ;;
  *)
    echo "Usage: rea-setup.sh <status|install|verify|remove> [apk_core|cross_platform|native_bin]" >&2
    exit 2
    ;;
esac
