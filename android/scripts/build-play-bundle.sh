#!/usr/bin/env bash
set -euo pipefail

unsigned=0
if [[ ${1:-} == --unsigned ]]; then
    unsigned=1
    shift
fi
if (($#)); then
    printf 'Usage: %s [--unsigned]\n' "$0" >&2
    exit 2
fi

PROJECT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$PROJECT"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17}"
ANDROID_SDK="${ANDROID_SDK_ROOT:?set ANDROID_SDK_ROOT to your Android SDK}"
: "${BUNDLETOOL:?set BUNDLETOOL to bundletool-all.jar}"
: "${PLAY_VERSION_CODE:?set PLAY_VERSION_CODE to a positive integer}"
: "${PLAY_VERSION_NAME:?set PLAY_VERSION_NAME}"
if [[ ! $PLAY_VERSION_CODE =~ ^[1-9][0-9]*$ ]]; then
    printf 'PLAY_VERSION_CODE must be a positive integer\n' >&2
    exit 2
fi
ANDROID_JAR="$ANDROID_SDK/platforms/android-37.0/android.jar"
BUILD_TOOLS="$ANDROID_SDK/build-tools/37.0.0"
WORK="$PROJECT/.build-tmp/play-bundle"
OUTPUT="$PROJECT/app/build/outputs/bundle/playRelease"
BUNDLE="$OUTPUT/app-play-release.aab"

rm -rf "$WORK"
mkdir -p "$WORK/compiled" "$WORK/generated" "$WORK/classes" "$WORK/dex" \
    "$WORK/module/manifest" "$WORK/module/dex" "$OUTPUT"
rm -f "$BUNDLE" "$OUTPUT/mapping.txt"
python3 ../tools/play_manifest.py app/src/main/AndroidManifest.xml "$WORK/AndroidManifest.xml"
python3 - "$WORK/AndroidManifest.xml" <<'PY'
from pathlib import Path
import sys

manifest = Path(sys.argv[1])
source = manifest.read_text()
old = '<manifest xmlns:android='
assert source.count(old) == 1 and 'package=' not in source.splitlines()[0]
manifest.write_text(source.replace(old, '<manifest package="os.opos.launcher" xmlns:android=', 1))
PY

"$BUILD_TOOLS/aapt2" compile --dir app/src/main/res -o "$WORK/compiled"
"$BUILD_TOOLS/aapt2" link --proto-format \
    -o "$WORK/resources.apk" -I "$ANDROID_JAR" \
    --manifest "$WORK/AndroidManifest.xml" \
    --java "$WORK/generated" \
    --proguard "$WORK/aapt-rules.pro" \
    --min-sdk-version 29 --target-sdk-version 36 \
    --version-code "$PLAY_VERSION_CODE" --version-name "$PLAY_VERSION_NAME" \
    -R "$WORK"/compiled/*.flat

python3 ../tools/play_sources.py app/src/main/java "$WORK/java"
find "$WORK/java" -name '*.java' -print0 |
    xargs -0 "$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 \
    -cp "$ANDROID_JAR" -d "$WORK/classes" \
    "$WORK/generated/os/opos/launcher/R.java"
find "$WORK/classes" -name '*.class' -print0 |
    xargs -0 "$JAVA_HOME/bin/java" -cp "$BUILD_TOOLS/lib/d8.jar" \
    com.android.tools.r8.R8 --release --min-api 29 --lib "$ANDROID_JAR" \
    --pg-conf "$WORK/aapt-rules.pro" \
    --pg-map-output "$OUTPUT/mapping.txt" --output "$WORK/dex"
if ! grep -q '^os\.opos\.launcher\.PlayAiLink -> ' "$OUTPUT/mapping.txt" ||
    grep -q '^os\.opos\.launcher\.AiClient -> ' "$OUTPUT/mapping.txt"; then
    printf 'The bundle is not the Play app: PlayAiLink is missing or the sideload AiClient is still in it\n' >&2
    rm -f "$OUTPUT/mapping.txt"
    exit 1
fi

unzip -q "$WORK/resources.apk" -d "$WORK/module"
mv "$WORK/module/AndroidManifest.xml" "$WORK/module/manifest/AndroidManifest.xml"
cp "$WORK/dex/classes.dex" "$WORK/module/dex/classes.dex"
(cd "$WORK/module" && zip -q -r "$WORK/base.zip" manifest dex res resources.pb)
"$JAVA_HOME/bin/java" -jar "$BUNDLETOOL" build-bundle \
    --modules="$WORK/base.zip" --output="$BUNDLE"

if ((unsigned)) || [[ -z ${PLAY_UPLOAD_KEYSTORE:-} ]]; then
    printf 'Unsigned Play bundle: %s\n' "$BUNDLE"
else
    set +x
    PLAY_UPLOAD_STORE_PASSWORD="$(security find-generic-password \
        -s os.opos.launcher.play-upload -a upload-keystore -w)"
    export PLAY_UPLOAD_STORE_PASSWORD
    "$JAVA_HOME/bin/jarsigner" -keystore "$PLAY_UPLOAD_KEYSTORE" \
        -storepass:env PLAY_UPLOAD_STORE_PASSWORD "$BUNDLE" upload
    unset PLAY_UPLOAD_STORE_PASSWORD
fi

"$JAVA_HOME/bin/java" -jar "$BUNDLETOOL" validate --bundle="$BUNDLE"
shasum -a 256 "$BUNDLE"
if (( !unsigned )) && [[ -n ${PLAY_UPLOAD_KEYSTORE:-} ]]; then
    certificate_sha256="$(LC_ALL=C "$JAVA_HOME/bin/keytool" -printcert -jarfile "$BUNDLE" |
        awk '/SHA256:/{print $2; exit}')"
    if [[ -z $certificate_sha256 ]]; then
        printf 'Signer certificate SHA-256 not found\n' >&2
        exit 1
    fi
    printf 'Signer certificate SHA-256: %s\n' "$certificate_sha256"
fi
