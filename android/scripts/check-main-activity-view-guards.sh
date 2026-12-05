#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source_file=app/src/main/java/os/opos/launcher/MainActivity.java

python3 - "$source_file" <<'PYTHON'
from pathlib import Path
import re
import sys

activity = Path(sys.argv[1])
main = activity.read_text()
scoreboard = activity.with_name("ScoreboardView.java").read_text()

def between(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]

assert not re.search(
    r"findViewById\(R\.id\.composer\)\.(setVisibility|setPadding|setMinimumHeight)"
    r"|findViewById\(R\.id\.question_label\)\.(setVisibility|setPadding|setText)", main
), "unguarded direct dereference of a redesigned-away view ID"
assert "if (composer == null) composer = findViewById(R.id.front_composer);" in main
for field in ("frontMasthead", "frontDateline", "frontScoreboard", "frontThumbBar", "frontDeviceBand"):
    if re.search(rf"{field}\.[A-Za-z]", main):
        assert re.search(rf"{field}\s*=", main), f"{field} is dereferenced but has no assignment"

cable = between(main, "void onReceive(Context context, Intent intent)", "schedule(0);")
assert "CABLE_SNAPSHOTS.observe(observed)" in cable
refresh = between(main, "private void refresh()", "private static long pollDelay")
assert refresh.count("!CABLE_SNAPSHOTS.accepts(cableGeneration)") == 2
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
assert "flushActiveNote()" in delete and 'activeNoteId = ""' in delete
assert 'setNoteTextFromStore("")' in delete
assert "saved.deleteAt()" in restore and "postDelayed(commitNoteDelete, remaining)" in restore
destroy = between(main, "protected void onDestroy", "private void refresh()")
assert "handler.removeCallbacks(commitNoteDelete)" in destroy
assert "handler.removeCallbacks(hideRewriteUndo)" in delete
listing = between(main, "private void renderNotebookList", "private void setNoteTextFromStore")
assert "noteRowLabels.clear()" in listing
back = between(main, "private void dismissNotesLayer", "private void unregisterNotesBack")
assert back.index("closeRewritePanel()") < back.index("leaveNoteEditor()")
assert "dismissNotesLayer()" in between(main, "public void onBackPressed", "private LinearLayout pageRoot")
notes_back = between(main, "private void registerNotesBack", "private void unregisterNotesBack")
assert "dismissNotesLayer()" in notes_back and "PRIORITY_DEFAULT" in notes_back
assert "setOffline(true)" in between(main, "private void showOffline", "private void showSnapshot")
assert "setOffline(false)" in between(main, "private void showSnapshot(JSONObject data, PostureContinuity continuity)", 'if (data.optBoolean("locked"))')
retry = between(main, "private void retryLane", "laneRetryRebind.put(pane, question)")
assert "latestRequestIds.put(sibling, id)" in retry
assert "latestAskedSeconds" in retry
assert "measuredRows != displayRows" in between(scoreboard, "void onLayout", "private int retryEnd")
assert "measuredRows != displayRows" in between(scoreboard, "void onDraw", "private void drawRetry")
assert "removeViewAt(2 * i)" in scoreboard and "retryTarget(index) == view" in scoreboard
assert "frameScheduled || offline" in scoreboard and "removeCallbacks(animationTick)" in scoreboard
assert 'if (PlayUiScope.showsLane(AppFlavor.PLAY, "phone")) paneOrder.add("phone")' in main
assert 'ordered.removeIf(pane -> !PlayUiScope.showsLane(AppFlavor.PLAY, pane))' in main
assert 'if (PlayUiScope.showsLane(AppFlavor.PLAY, "phone")) result.add("phone")' in main
assert 'rewriteButton.setVisibility(PlayUiScope.showsRewrite(AppFlavor.PLAY)' in main
assert 'rewrite.setVisibility(PlayUiScope.showsRewrite(AppFlavor.PLAY)' in main
assert 'if (!PlayUiScope.showsRewrite(AppFlavor.PLAY)) return;' in between(
    main, "private void showRewriteChoices()", "private void renderRewritePanel")
assert 'if (!PlayUiScope.showsRewrite(AppFlavor.PLAY)) return;' in between(
    main, "private void runRewritePreset", "private void showRunningRewrite")
PYTHON

echo "MainActivity view guard scan passed"
