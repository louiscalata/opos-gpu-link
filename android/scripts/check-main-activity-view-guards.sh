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

python3 - "$source_file" <<'PYTHON'
from pathlib import Path
import sys

activity = Path(sys.argv[1])
main = activity.read_text()
scoreboard = activity.with_name("ScoreboardView.java").read_text()

def between(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]

cable = between(main, "void onReceive(Context context, Intent intent)", "schedule(0);")
assert "laneHealth.observeCable(observed, SystemClock.elapsedRealtime())" in cable
dialog = between(main, "private void showNotebookTitleDialog", "private void createNote()")
assert dialog.index("validateNotebookTitle(") < dialog.index("title.setError(") < dialog.index("notebookStore.upsert(")
restore = between(main, "private void restoreNotes", "protected void onSaveInstanceState")
assert "showNoteEditor(saved.title(), saved.body()" in restore
assert "restoreNoteSelection(noteTitleInput" in restore and "restoreNoteSelection(notes" in restore
assert "panelRewrite = rewrite.work()" in restore and "showRunningRewrite()" in restore
assert "saveActiveNote(" not in restore and "saveEditedNote(" not in restore
assert "notes.setSaveEnabled(false)" in main
retain = between(main, "public Object onRetainNonConfigurationInstance", "private RetainedNotes captureNotes")
assert retain.index("captureNotes()") < retain.index("panelRewrite = null")
assert "handler.removeCallbacks(checkPanelRewrite)" in retain

delete = between(main, "private void queueNoteDelete", "private void configureNoteDeleteUndo")
assert "++noteSaveRevision" in delete and 'activeNoteId = ""' in delete
assert 'setNoteTextFromStore("")' in delete
assert "saved.deleteAt()" in restore and "postDelayed(commitNoteDelete, remaining)" in restore
destroy = between(main, "protected void onDestroy", "private void refresh()")
assert "handler.removeCallbacks(commitNoteDelete)" in destroy
persist = between(main, "synchronized (NOTE_WRITES)", "private void flushActiveNote")
assert persist.index("save.revision != noteSaveRevision") < persist.index("notebookStore.upsert(save.note)")
commit = between(main, "private void commitPendingNoteDelete", "private void closeNotesPage")
assert "synchronized (NOTE_WRITES)" in commit
assert "handler.removeCallbacks(hideRewriteUndo)" in delete
back = between(main, "private void dismissNotesLayer", "private void unregisterNotesBack")
assert back.index("closeRewritePanel()") < back.index("leaveNoteEditor()")
assert "dismissNotesLayer()" in between(main, "public void onBackPressed", "private LinearLayout pageRoot")
notes_back = between(main, "private void registerNotesBack", "private void unregisterNotesBack")
assert "dismissNotesLayer()" in notes_back and "PRIORITY_DEFAULT" in notes_back
assert "frontScoreboard.setOffline(true)" in between(main, "private void showOffline", "private void showSnapshot")
assert "frontScoreboard.setOffline(false)" in between(main, "private void showSnapshot(JSONObject data, PostureContinuity continuity)", 'if (data.optBoolean("locked"))')
retry = between(main, "private void retryLane", "laneRetryRebind.put(pane, question)")
assert "latestRequestIds.put(sibling, id)" in retry
assert "latestAskedSeconds" in retry
assert "measuredRows != displayRows" in between(scoreboard, "void onLayout", "private int retryEnd")
assert "measuredRows != displayRows" in between(scoreboard, "void onDraw", "private void drawRetry")
assert "removeViewAt(2 * i)" in scoreboard and "retryTarget(index) == view" in scoreboard
assert "frameScheduled || offline" in scoreboard and "removeCallbacks(animationTick)" in scoreboard
PYTHON

if [[ "$fail" -ne 0 ]]; then exit 1; fi
echo "MainActivity view guard scan passed"
