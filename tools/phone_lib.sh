# Shared by phone_check.sh, shower_check.sh, network_check.sh and overnight.sh, which source it from the repository's root.
export PATH="$PWD/tools/bin:$PATH"

say() { printf '\n== %s\n' "$*"; }

need_tools() { for t in "$@"; do command -v "$t" >/dev/null || { echo "missing: $t"; exit 1; }; done; }

need_pillow() { python3 -c "import PIL" 2>/dev/null || { echo "missing: Python Pillow (pip install pillow, or the python-pillow package)"; exit 1; }; }

battery() { adb shell dumpsys battery | awk '/ level:/{l=$2} /(AC|USB|Wireless) powered: true/{p=1} END{print l "%" (p ? " charging" : " on battery")}'; }

# Stops without a phone; else says which phone and which version of the code this run is about.
need_phone() {
  adb get-state >/dev/null 2>&1 || { echo "phone not on adb (Wi-Fi address in tools/bin/phone_wifi, or plug in USB)"; exit 1; }
  echo "phone: $(adb shell getprop ro.product.model | tr -d '\r'), battery $(battery)"
  echo "commit: $(git rev-parse --short HEAD) on $(git rev-parse --abbrev-ref HEAD)"
}

# build_and_install <folder for build.log>
build_and_install() {
  say "Build and install (debug)"
  native/build.sh update || exit 1  # the engine this version was made for
  ./gradlew :app:assembleDebug 2>&1 | tee "$1/build.log" | tail -3 || exit 1
  adb install -r app/build/outputs/apk/debug/app-debug.apk | tail -1 || exit 1
}
