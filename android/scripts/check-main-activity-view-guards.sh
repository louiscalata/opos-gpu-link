#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source_file=app/src/main/java/os/opos/launcher/MainActivity.java

fail=0
if rg -n "findViewById\\(R\\.id\\.composer\\)\\.(setVisibility|setPadding|setMinimumHeight)|findViewById\\(R\\.id\\.question_label\\)\\.(setVisibility|setPadding|setText)" "$source_file"; then
  echo "unguarded direct dereference of a redesigned-away view ID" >&2
  fail=1
fi

if ! rg -q "if \(composer == null\) composer = findViewById\(R\.id\.front_composer\);" "$source_file"; then
  echo "composer lookup does not resolve the redesigned ID" >&2
  fail=1
fi

for field in frontMasthead frontDateline frontScoreboard frontThumbBar frontDeviceBand; do
  assignments=$(rg -c "${field}\\s*=" "$source_file" || true)
  dereferences=$(rg -c "${field}\\.[A-Za-z]" "$source_file" || true)
  if [[ -n "$dereferences" && ( -z "$assignments" || "$assignments" == 0 ) ]]; then
    echo "${field} is dereferenced but has no assignment" >&2
    fail=1
  fi
done

if ! sed -n '/void onReceive(Context context, Intent intent)/,/schedule(0);/p' "$source_file" |
    rg 'cableSnapshotGeneration\+\+' >/dev/null; then
  echo "cable events must invalidate in-flight snapshots" >&2
  fail=1
fi
if [[ $(sed -n '/private void refresh()/,/private static long pollDelay/p' "$source_file" |
    rg -c 'cableGeneration != cableSnapshotGeneration' || true) != 2 ]]; then
  echo "both refresh callbacks must reject pre-cable-event results" >&2
  fail=1
fi

if [[ "$fail" -ne 0 ]]; then exit 1; fi
echo "MainActivity view guard scan passed"
