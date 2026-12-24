#!/usr/bin/env python3
"""check_api.py <sdk folder> <folder with the .so files>: fails when a library needs a function that the oldest supported Android lacks.

Such a library does not load there at all ("cannot locate symbol"), and nothing else notices it: the linker lets it pass."""
import glob
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def symbols(nm, path, *options):
    """(kind, name) pairs; versions such as @LIBC are cut off."""
    out = subprocess.run([nm, "-D", *options, path], capture_output=True, text=True, check=True).stdout
    return {(line.split()[-2], line.split()[-1].split("@")[0]) for line in out.splitlines() if line.split()}


def main(sdk, folder):
    with open(os.path.join(ROOT, "player", "build.gradle.kts")) as f:
        api = re.search(r"minSdk\s*=\s*(\d+)", f.read()).group(1)
    toolchain = glob.glob(os.path.join(sdk, "android-ndk-*", "toolchains", "llvm", "prebuilt", "*"))[0]
    nm = os.path.join(toolchain, "bin", "llvm-nm")
    lib = os.path.join(toolchain, "sysroot", "usr", "lib", "aarch64-linux-android")
    ours = sorted(glob.glob(os.path.join(folder, "*.so")))
    # libc++.so there is only a text file that points to the shared one.
    system = [p for p in glob.glob(os.path.join(lib, api, "*.so")) if not p.endswith("libc++.so")] + [os.path.join(lib, "libc++_shared.so")]
    if not ours or len(system) < 2:
        sys.exit(f"check_api: nothing to check in {folder}, or no Android {api} libraries in {toolchain}")
    there = {name for path in ours + system for _, name in symbols(nm, path, "--defined-only")}
    missing = [f"{os.path.basename(path)}: {name}" for path in ours
               for kind, name in sorted(symbols(nm, path, "--undefined-only")) if kind == "U" and name not in there]
    if missing:
        sys.exit(f"Not on Android API {api}, so the app would not start there:\n  " + "\n  ".join(missing))
    print(f"All {len(ours)} libraries load on Android API {api}")


if __name__ == "__main__":
    main(*sys.argv[1:])
