#!/usr/bin/env bash
set -euo pipefail

usage() {
    cat <<'EOF'
Usage: tools/demo-deploy.sh [--dry-run] [--smoke-question TEXT] [REF [SSH_HOST [ADB_SERIAL [ADB_PATH [MODEL_PATH]]]]]

Defaults: main, m5-tb. ADB_PATH and MODEL_PATH are required unless using --dry-run.
EOF
}

dry_run=0
smoke_question=
while (($#)); do
    case "$1" in
        --dry-run) dry_run=1; shift ;;
        --smoke-question) (($# >= 2)) || { usage >&2; exit 2; }; smoke_question=$2; shift 2 ;;
        --help|-h) usage; exit 0 ;;
        *) break ;;
    esac
done

ref=${1:-main}
host=${2:-m5-tb}
serial=${3:-}
adb=${4:-}
model=${5:-}
if ((!dry_run)) && [[ -z $serial || -z $adb || -z $model ]]; then
    usage >&2
    exit 2
fi

quote_command() {
    printf '%q ' "$@"
    printf '\n'
}

host_script=$(cat <<'HOST_SCRIPT'
set -euo pipefail
log() { printf '\n==> %s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
ref=$1 serial=$2 adb=$3 model=$4 question=$5
root="$HOME/Library/Application Support/OPOS GPU Link/deployments"
mkdir -p "$root" || fail "cannot create deployment directory: $root"
stamp=$(date +%Y%m%d-%H%M%S)
tree="$root/$stamp"
mkdir "$tree" || fail "cannot create deployment tree: $tree"

log "export ref $ref to $tree"
git archive --format=tar "$ref" | tar -xf - -C "$tree" || fail "git archive failed for ref: $ref"

if [[ ! -d "$tree/companion/runtime" ]]; then
    running_tree=$(python3 - <<'PY'
import plistlib
from pathlib import Path
p = Path.home() / "Library/LaunchAgents/os.opos.gpulink.companion.plist"
try:
    data = plistlib.loads(p.read_bytes())
    print(data.get("WorkingDirectory", ""))
except (OSError, plistlib.InvalidFileException):
    pass
PY
    )
    if [[ -n $running_tree && -d "$running_tree/companion/runtime" ]]; then
        log "copy companion runtime from the running tree"
        mkdir -p "$tree/companion/runtime" || fail "cannot create runtime directory"
        cp -R "$running_tree/companion/runtime/." "$tree/companion/runtime/" || fail "runtime copy failed"
    fi
fi

log "build and verify APK with host debug keystore"
cd "$tree"
JAVA_HOME=${JAVA_HOME:?host JAVA_HOME must point to JDK 17} ANDROID_SDK_ROOT=${ANDROID_SDK_ROOT:?host ANDROID_SDK_ROOT must point to Android SDK} ./android/scripts/build-debug-apk.sh || fail "APK build failed"
"$ANDROID_SDK_ROOT/build-tools/37.0.0/apksigner" verify --verbose --print-certs "$tree/android/app/build/outputs/apk/debug/app-debug.apk" || fail "APK signer verification failed"

log "back up app data before install"
backup="$root/$stamp-app-data.tar"
"$adb" -s "$serial" exec-out run-as os.opos.launcher tar -cf - . > "$backup" || fail "app data backup failed: $backup"

log "install APK with adb install -r"
"$adb" -s "$serial" install -r "$tree/android/app/build/outputs/apk/debug/app-debug.apk" || fail "APK install failed"

log "install login agent"
cd "$tree/companion"
python3 gpu_link_login_agent.py --model-path "$model" --serial "$serial" --adb "$adb" install || fail "login agent install failed"

log "wait for companion readiness"
logfile="$HOME/Library/Logs/OPOS GPU Link/companion.out.log"
ready=0
for ((i=0; i<120; i++)); do
    if [[ -f $logfile ]] && rg -Fq 'Ready for questions on the phone' "$logfile"; then ready=1; break; fi
    sleep 1
done
((ready)) || fail "readiness text not found in $logfile"

if [[ -n $question ]]; then
    log "send smoke question on inner display and confirm answer"
    "$adb" -s "$serial" shell input -d 0 tap 540 900 || fail "could not tap question field on inner display"
    "$adb" -s "$serial" shell input -d 0 text "${question// /%s}" || fail "could not enter smoke question"
    "$adb" -s "$serial" shell input -d 0 keyevent 66 || fail "could not submit smoke question"
    answered=0
    for ((i=0; i<120; i++)); do
        if rg -Fq 'Answer started' "$logfile"; then answered=1; break; fi
        sleep 1
    done
    ((answered)) || fail "Answer started not found in $logfile"
fi
log "deployment complete"
HOST_SCRIPT
)

remote_args=("$ref" "$serial" "$adb" "$model" "$smoke_question")
if ((dry_run)); then
    printf 'DRY RUN: host commands (SSH not executed)\n'
    quote_command ssh "$host" "bash -s -- $(printf '%q ' "${remote_args[@]}")" '<' '<embedded host script>'
    printf '  1. git archive --format=tar %q | tar -xf - -C "$tree"\n' "$ref"
    printf '  2. ./android/scripts/build-debug-apk.sh; apksigner verify --verbose --print-certs "$APK"\n'
    printf '  3. %q -s %q exec-out run-as os.opos.launcher tar -cf - . > "$backup"\n' "$adb" "$serial"
    printf '  4. %q -s %q install -r "$APK"\n' "$adb" "$serial"
    printf '  5. python3 gpu_link_login_agent.py --model-path %q --serial %q --adb %q install\n' "$model" "$serial" "$adb"
    printf '  6. wait for Ready for questions on the phone in companion.out.log\n'
    if [[ -n $smoke_question ]]; then
        printf '  7. %q -s %q shell input -d 0 ... %q; wait for Answer started\n' "$adb" "$serial" "$smoke_question"
    fi
    while IFS= read -r line; do [[ -n $line ]] && printf '  %s\n' "$line"; done <<< "$host_script"
    exit 0
fi

printf '%s\n' "$host_script" | ssh "$host" bash -s -- "${remote_args[@]}" || {
    printf 'ERROR: deploy failed on SSH host %s\n' "$host" >&2
    exit 1
}
