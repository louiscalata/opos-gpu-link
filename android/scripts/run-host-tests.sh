#!/bin/bash
set -euo pipefail
compile_app=0
if [[ ${1:-} == --compile-app ]]; then
  compile_app=1
  shift
fi
if (($#)); then
  printf 'Usage: %s [--compile-app]\n' "$0" >&2
  exit 2
fi
cd "$(dirname "$0")/.."
JDK="${JAVA_HOME:?set JAVA_HOME to a JDK 17}"
OUT=.build-tmp/host-tests
rm -rf "$OUT"; mkdir -p "$OUT"
sources=()
for file in app/src/main/java/os/opos/launcher/*.java; do
  case "${file##*/}" in
    AiClient.java|AiLink.java|AiLinks.java|AnswerKeystore.java|PairingKeystore.java|PlayAiLink.java|AnswerMarkdown.java|AndroidPlayLink.java|BootReceiver.java|FoldingWindow.java|GpuLinkActivity.java|HingeProbe.java|LinedNotesEditText.java|LinkWatcherService.java|MainActivity.java|PairingSheetBuilder.java|PlayTlsIdentity.java|SendEditText.java) ;;
    *) sources+=("$file") ;;
  esac
done
"$JDK/bin/javac" --release 17 -encoding UTF-8 -d "$OUT" "${sources[@]}" tests/*.java \
    tests/stubs/android/R.java tests/stubs/android/net/nsd/*.java tests/stubs/android/os/*.java tests/stubs/android/{animation,content,content/res,graphics,graphics/drawable,text,text/style,util,view,view/accessibility,widget}/*.java
count=0
for file in tests/*Test.java; do
  class="${file##*/}"; class="${class%.java}"
  "$JDK/bin/java" -cp "$OUT" "os.opos.launcher.$class"
  count=$((count + 1))
done
if ((compile_app)); then
  scripts/build-debug-apk.sh --compile-only
fi
echo "JAVA_CLASSES_PASSED=$count"
