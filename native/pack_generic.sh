#!/usr/bin/env bash
# Prepares the generic libraries (TUNED=0 native/build.sh) for the APK, next to the tuned ones: libX.so is copied
# as libX_generic.so. The name inside the file (SONAME) stays libX.so, which is how Android's linker matches
# an already loaded library, so nothing has to be patched (MpvNative loads them in dependency order).
set -euo pipefail
cd "$(dirname "$0")/.."
src=native/out/generic/arm64-v8a
dst=native/out/generic-apk/arm64-v8a
[[ -f "$src/libmpv.so" ]] || { echo "no generic libraries: run TUNED=0 native/build.sh" >&2; exit 1; }
readelf_bin=$(command -v readelf || command -v llvm-readelf) || { echo "readelf not found (binutils)" >&2; exit 1; }
mkdir -p "$dst"
for name in avutil swresample swscale avcodec avformat avfilter mpv; do
	lib="$src/lib$name.so"
	[[ -f "$lib" ]] || { echo "missing $lib" >&2; exit 1; }
	"$readelf_bin" -d "$lib" | grep -q "SONAME.*\[lib$name\.so\]" || { echo "$lib: SONAME is not lib$name.so" >&2; exit 1; }
	cp "$lib" "$dst/lib${name}_generic.so"
done
echo "Generic libraries ready for the APK: $dst"
