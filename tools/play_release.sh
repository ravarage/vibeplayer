#!/bin/bash
# Builds a signed Android App Bundle (.aab) for Google Play without changing the
# debug-signed GitHub/local APK workflow in tools/release.sh.
#
# Signing credentials come from gitignored keystore.properties in the repo root:
#   storeFile=/home/you/.android/vibeplayer-release.jks   (optional; defaults to ~/.android/vibeplayer-release.jks)
#   storePassword=...
#   keyAlias=...
#   keyPassword=...                                       (optional; defaults to storePassword)
# Or from environment variables: KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD.
#
#   tools/play_release.sh
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
OUT="dist/$VERSION"
AAB="KeiPlayer-$VERSION-arm64.aab"

echo "== Verify native libraries are up to date"
native/build.sh update
TUNED=0 native/build.sh update

echo "== Build Play Store App Bundle $VERSION (code $CODE)"
./gradlew :app:bundleRelease -Pplaystore

mkdir -p "$OUT"
cp app/build/outputs/bundle/release/app-release.aab "$OUT/$AAB"

echo "== Verify bundle contents, 16 KB alignment, and signature"
python3 - "$OUT/$AAB" <<'PY'
import io, os, struct, sys, zipfile

aab = sys.argv[1]
required = {"libmpv.so", "libmpv_generic.so"}
found = set()
bad_align = []

with zipfile.ZipFile(aab) as z:
    names = z.namelist()
    manifest = z.read("base/manifest/AndroidManifest.xml")
    if b"com.ravarage.keiplayer" not in manifest:
        sys.exit("ERROR: expected applicationId com.ravarage.keiplayer in AAB manifest")
    shortcut = z.read("base/res/xml/shortcuts.xml")
    if b"com.ravarage.keiplayer" not in shortcut:
        sys.exit("ERROR: shortcuts.xml does not target com.ravarage.keiplayer")
    print("OK: manifest and shortcuts.xml use com.ravarage.keiplayer")
    if not any(n.endswith("baseline.prof") for n in names):
        print("WARN: no baseline.prof found in AAB")
    for name in sorted(names):
        if name.startswith("base/lib/arm64-v8a/") and name.endswith(".so"):
            base = os.path.basename(name)
            found.add(base)
            data = z.read(name)
            if data[:4] != b"\x7fELF":
                continue
            e_phoff = struct.unpack_from("<Q", data, 32)[0]
            e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
            min_align = min(
                struct.unpack_from("<Q", data, e_phoff + i * e_phentsize + 48)[0]
                for i in range(e_phnum)
                if struct.unpack_from("<I", data, e_phoff + i * e_phentsize)[0] == 1
            )
            if min_align < 0x4000:
                bad_align.append((base, hex(min_align)))

missing = required - found
if missing:
    sys.exit(f"ERROR: missing required native libs: {sorted(missing)}")
if bad_align:
    sys.exit(f"ERROR: native libs not 16 KB aligned: {bad_align}")

print(f"OK: {len(found)} arm64-v8a .so libs present, all >= 16 KB aligned")
PY

if command -v keytool >/dev/null 2>&1; then
  CERT_OUT=$(keytool -printcert -jarfile "$OUT/$AAB" 2>&1 || true)
  if grep -q "CN=Android Debug" <<<"$CERT_OUT"; then
    echo "ERROR: AAB is signed with the Android Debug certificate!" >&2
    exit 1
  fi
  echo "$CERT_OUT" | grep -E "Owner:|Issuer:|Valid from:|SHA256:" || true
fi

if command -v jarsigner >/dev/null 2>&1; then
  jarsigner -verify "$OUT/$AAB" >/dev/null
  echo "OK: jarsigner verified signature"
fi

(cd "$OUT" && sha256sum "$AAB" > "$AAB.sha256" && cat "$AAB.sha256")
echo "Ready for Google Play Console upload: $OUT/$AAB"
