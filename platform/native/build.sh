#!/usr/bin/env bash
# Builds libcwl.a (C glue + generated Wayland protocol code) into $1.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:-$here/../build/native}"
mkdir -p "$out/obj"
cflags="-std=c11 -O2 -fPIC -Wall $(pkg-config --cflags wayland-client xkbcommon egl)"
objs=()
for src in "$here/cwl.c" "$here/cwl_gl.c" "$here"/gen/*-protocol.c; do
    o="$out/obj/$(basename "${src%.c}").o"
    cc $cflags -c "$src" -o "$o"
    objs+=("$o")
done
rm -f "$out/libcwl.a"
ar rcs "$out/libcwl.a" "${objs[@]}"
