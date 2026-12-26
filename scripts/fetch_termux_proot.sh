#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="$REPO_ROOT/app/src/main/jniLibs/arm64-v8a"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

REPO_BASE="https://packages.termux.dev/apt/termux-main"
INDEX_URL="$REPO_BASE/dists/stable/main/binary-aarch64/Packages"
INDEX_FILE="$WORK_DIR/Packages"

mkdir -p "$OUT_DIR"

echo "[fetch_termux_proot] Fetching Termux aarch64 package index..."
curl -fsSL --retry 3 --retry-delay 2 "$INDEX_URL" -o "$INDEX_FILE"

fetch_and_extract() {
    local pkg="$1"
    local filename sha256 deb_file ext_dir
    filename="$(awk -v p="$pkg" '$0=="Package: "p{f=1; next} f && /^$/{exit} f && /^Filename: /{print $2; exit}' "$INDEX_FILE")"
    sha256="$(awk -v p="$pkg" '$0=="Package: "p{f=1; next} f && /^$/{exit} f && /^SHA256: /{print $2; exit}' "$INDEX_FILE")"

    if [[ -z "$filename" || -z "$sha256" ]]; then
        echo "[fetch_termux_proot] ERROR: Could not locate package '$pkg' in index." >&2
        exit 1
    fi

    deb_file="$WORK_DIR/${pkg}.deb"
    ext_dir="$WORK_DIR/ext_${pkg}"
    mkdir -p "$ext_dir"

    echo "[fetch_termux_proot] Downloading $pkg ($filename)..."
    curl -fsSL --retry 3 --retry-delay 2 "$REPO_BASE/$filename" -o "$deb_file"

    local actual_sha
    actual_sha="$(sha256sum "$deb_file" | awk '{print $1}')"
    if [[ "$actual_sha" != "$sha256" ]]; then
        echo "[fetch_termux_proot] ERROR: SHA-256 mismatch for $pkg! expected=$sha256 actual=$actual_sha" >&2
        exit 1
    fi
    echo "[fetch_termux_proot] Verified SHA-256 for $pkg: $actual_sha"

    (cd "$ext_dir" && ar x "$deb_file")
    local data_tar
    data_tar="$(find "$ext_dir" -maxdepth 1 -name 'data.tar.*' | head -n 1)"
    if [[ -z "$data_tar" ]]; then
        echo "[fetch_termux_proot] ERROR: No data.tar.* found in $pkg.deb" >&2
        exit 1
    fi
    tar -xf "$data_tar" -C "$ext_dir"
}

fetch_and_extract "proot"
fetch_and_extract "libtalloc"
fetch_and_extract "libandroid-shmem"

PREFIX_REL="data/data/com.termux/files/usr"

PROOT_BIN="$WORK_DIR/ext_proot/$PREFIX_REL/bin/proot"
LOADER_BIN="$WORK_DIR/ext_proot/$PREFIX_REL/libexec/proot/loader"
TALLOC_LIB="$(find "$WORK_DIR/ext_libtalloc/$PREFIX_REL/lib" -maxdepth 1 -name 'libtalloc.so*' -type f | head -n 1)"
SHMEM_LIB="$(find "$WORK_DIR/ext_libandroid-shmem/$PREFIX_REL/lib" -maxdepth 1 -name 'libandroid-shmem.so*' -type f | head -n 1)"

if [[ ! -f "$PROOT_BIN" || ! -f "$LOADER_BIN" || -z "$TALLOC_LIB" || -z "$SHMEM_LIB" ]]; then
    echo "[fetch_termux_proot] ERROR: Missing expected binaries after extraction." >&2
    exit 1
fi

cp -f "$PROOT_BIN" "$OUT_DIR/libproot.so"
cp -f "$LOADER_BIN" "$OUT_DIR/libproot_loader.so"
cp -f "$TALLOC_LIB" "$OUT_DIR/libtalloc.so"
cp -f "$SHMEM_LIB" "$OUT_DIR/libandroid-shmem.so"

chmod 755 "$OUT_DIR/libproot.so" "$OUT_DIR/libproot_loader.so" "$OUT_DIR/libtalloc.so" "$OUT_DIR/libandroid-shmem.so"

echo "[fetch_termux_proot] Bundled official Termux ARM64 PRoot libraries into $OUT_DIR:"
ls -lh "$OUT_DIR"
