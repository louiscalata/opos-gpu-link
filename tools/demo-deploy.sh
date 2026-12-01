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
python_arg=
port_arg=
serial_arg=
adb_arg=
model_arg=
log_dir_arg=
while (($#)); do
    case "$1" in
        --dry-run) dry_run=1; shift ;;
        --smoke-question) (($# >= 2)) || { usage >&2; exit 2; }; smoke_question=$2; shift 2 ;;
        --python|--port|--serial|--agent-adb|--model-path|--log-dir)
            (($# >= 2)) || { usage >&2; exit 2; }
            case "$1" in
                --python) python_arg=$2 ;;
                --port) port_arg=$2 ;;
                --serial) serial_arg=$2 ;;
                --agent-adb) adb_arg=$2 ;;
                --model-path) model_arg=$2 ;;
                --log-dir) log_dir_arg=$2 ;;
            esac
            shift 2 ;;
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
setopt sh_word_split
log() { printf '\n==> %s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
serial=$1 adb=$2 model=$3 question=$4
python_override=$5 port_override=$6 serial_override=$7 adb_override=$8 model_override=$9 log_dir_override=${10} tree=$11
root="$HOME/Library/Application Support/OPOS GPU Link/deployments"
mkdir -p "$root" || fail "cannot create deployment directory: $root"
stamp=${tree##*/}
[[ -d $tree ]] || fail "deployment archive was not extracted: $tree"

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
plist="$HOME/Library/LaunchAgents/os.opos.gpulink.companion.plist"
plist_values=$(python3 - "$plist" <<'PY'
import plistlib
import sys
from pathlib import Path
p = Path(sys.argv[1])
try:
    args = plistlib.loads(p.read_bytes()).get("ProgramArguments", [])
except (OSError, plistlib.InvalidFileException):
    args = []
keys = {"--port": "", "--serial": "", "--adb": "", "--model-path": "", "--log-dir": ""}
python = args[0] if args else ""
i = 1
while i < len(args):
    key = args[i]
    if key == "--python" and i + 1 < len(args):
        python = args[i + 1]; i += 2; continue
    if key in keys and i + 1 < len(args):
        keys[key] = args[i + 1]; i += 2; continue
    i += 1
print("\n".join([python] + [keys[k] for k in ("--port", "--serial", "--adb", "--model-path", "--log-dir")]))
PY
)
plist_lines=($=plist_values)
plist_python=${plist_lines[1]:-}
plist_port=${plist_lines[2]:-}
plist_serial=${plist_lines[3]:-}
plist_adb=${plist_lines[4]:-}
plist_model=${plist_lines[5]:-}
plist_log_dir=${plist_lines[6]:-}
python=${python_override:-$plist_python}
if [[ -z $python ]]; then
    for candidate in python3.13 python3.12 python3.11 python3.10; do
        if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import sys; raise SystemExit(sys.version_info < (3, 10))'; then python=$(command -v "$candidate"); break; fi
    done
fi
[[ -n $python ]] || fail "no Python 3.10+ interpreter found; pass --python or install Python 3.10+"
"$python" -c 'import sys; raise SystemExit(sys.version_info < (3, 10))' || fail "Python 3.10 or newer is required: $python"
port=${port_override:-$plist_port}
agent_serial=${serial_override:-$serial:-$plist_serial}
agent_adb=${adb_override:-$adb:-$plist_adb}
agent_model=${model_override:-$model:-$plist_model}
agent_log_dir=${log_dir_override:-$plist_log_dir}
agent_args=(--python "$python")
[[ -z $port ]] || agent_args+=(--port "$port")
[[ -z $agent_serial ]] || agent_args+=(--serial "$agent_serial")
[[ -z $agent_adb ]] || agent_args+=(--adb "$agent_adb")
[[ -z $agent_model ]] || agent_args+=(--model-path "$agent_model")
[[ -z $agent_log_dir ]] || agent_args+=(--log-dir "$agent_log_dir")
"$python" gpu_link_login_agent.py "${agent_args[@]}" install || fail "login agent install failed"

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

remote_args=("$serial" "$adb" "$model" "$smoke_question" "$python_arg" "$port_arg" "$serial_arg" "$adb_arg" "$model_arg" "$log_dir_arg")
if ((dry_run)); then
    printf 'DRY RUN: host commands (SSH not executed)\n'
    printf '  1. git archive --format=tar %s | ssh %s "mkdir -p \\\"$tree\\\" && tar -xf - -C \\\"$tree\\\""\n' "$ref" "$host"
    printf '  host shell: zsh; tree: "$HOME/Library/Application Support/OPOS GPU Link/deployments/$stamp"\n'
    printf '  2. zsh -s -- serial adb model question agent-overrides tree\n'
    printf '  2. ./android/scripts/build-debug-apk.sh; apksigner verify --verbose --print-certs "$APK"\n'
    printf '  3. %q -s %q exec-out run-as os.opos.launcher tar -cf - . > "$backup"\n' "$adb" "$serial"
    printf '  4. %q -s %q install -r "$APK"\n' "$adb" "$serial"
    printf '  5. "$python" gpu_link_login_agent.py --python "$python" --port "$port" --serial "$agent_serial" --adb "$agent_adb" --model-path "$agent_model" --log-dir "$agent_log_dir" install\n'
    printf '  6. wait for Ready for questions on the phone in companion.out.log\n'
    if [[ -n $smoke_question ]]; then
        printf '  7. %q -s %q shell input -d 0 ... %q; wait for Answer started\n' "$adb" "$serial" "$smoke_question"
    fi
    while IFS= read -r line; do [[ -n $line ]] && printf '  %s\n' "$line"; done <<< "$host_script"
    exit 0
fi

stamp=$(date +%Y%m%d-%H%M%S)
tree="$HOME/Library/Application Support/OPOS GPU Link/deployments/$stamp"
remote_args+=("$tree")
git archive --format=tar "$ref" | ssh "$host" "mkdir -p \"$tree\" && tar -xf - -C \"$tree\"" || {
    printf 'ERROR: local archive transfer failed for ref %s\n' "$ref" >&2
    exit 1
}
printf '%s\n' "$host_script" | ssh "$host" zsh -s -- "${remote_args[@]}" || {
    printf 'ERROR: deploy failed on SSH host %s\n' "$host" >&2
    exit 1
}
