#!/usr/bin/env bash
set -euo pipefail

usage() {
    cat <<'EOF'
Usage: tools/demo-deploy.sh [--dry-run] [--ssh-config FILE] [--java-home DIR] [--android-sdk DIR] [--backend llamacpp|mlx] [--mlx-python PATH --mlx-model DIR] [--smoke-question TEXT] [REF [SSH_HOST [ADB_SERIAL [ADB_PATH [MODEL_PATH]]]]]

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
backend_arg=
mlx_python_arg=
mlx_model_arg=
ssh_config=${DEMO_SSH_CONFIG:-}
host_env=""
while (($#)); do
    case "$1" in
        --dry-run) dry_run=1; shift ;;
        --java-home) (($# >= 2)) || { usage >&2; exit 2; }; host_env+="JAVA_HOME=$(printf %q "$2") "; shift 2 ;;
        --android-sdk) (($# >= 2)) || { usage >&2; exit 2; }; host_env+="ANDROID_SDK_ROOT=$(printf %q "$2") "; shift 2 ;;
        --ssh-config) (($# >= 2)) || { usage >&2; exit 2; }; ssh_config=$2; shift 2 ;;
        --smoke-question) (($# >= 2)) || { usage >&2; exit 2; }; smoke_question=$2; shift 2 ;;
        --python|--port|--serial|--agent-adb|--model-path|--log-dir|--backend|--mlx-python|--mlx-model)
            (($# >= 2)) || { usage >&2; exit 2; }
            case "$1" in
                --python) python_arg=$2 ;;
                --port) port_arg=$2 ;;
                --serial) serial_arg=$2 ;;
                --agent-adb) adb_arg=$2 ;;
                --model-path) model_arg=$2 ;;
                --log-dir) log_dir_arg=$2 ;;
                --backend) backend_arg=$2 ;;
                --mlx-python) mlx_python_arg=$2 ;;
                --mlx-model) mlx_model_arg=$2 ;;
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
if [[ -n $backend_arg && $backend_arg != llamacpp && $backend_arg != mlx ]]; then
    usage >&2
    exit 2
fi
if ((!dry_run)) && [[ -z $serial || -z $adb || ( -z $model && $backend_arg != mlx ) ]]; then
    usage >&2
    exit 2
fi

host_script=$(cat <<'HOST_SCRIPT'
set -euo pipefail
setopt sh_word_split
log() { printf '\n==> %s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
serial=$1 adb=$2 model=$3 question=$4
python_override=$5 port_override=$6 serial_override=$7 adb_override=$8 model_override=$9 log_dir_override=${10} stamp=$11
backend_override=${12} mlx_python_override=${13} mlx_model_override=${14}
root="$HOME/Library/Application Support/OPOS GPU Link/deployments"
mkdir -p "$root" || fail "cannot create deployment directory: $root"
tree="$root/$stamp"
[[ -d $tree ]] || fail "deployment archive was not extracted: $tree"

log "prepare companion runtime"
cd "$tree/companion"
plist="$HOME/Library/LaunchAgents/os.opos.gpulink.companion.plist"
previous_plist="$root/$stamp-previous-companion.plist"
[[ -f $plist ]] || fail "current companion plist is unavailable; refusing to replace the running agent"
cp "$plist" "$previous_plist" || fail "could not back up current companion plist"
plist_values=$(python3 - "$plist" "$backend_override" <<'PY'
import plistlib
import sys
from pathlib import Path
p = Path(sys.argv[1])
try:
    args = plistlib.loads(p.read_bytes()).get("ProgramArguments", [])
except (OSError, plistlib.InvalidFileException):
    sys.exit("ERROR: invalid companion plist; refusing to replace the running agent")
options = [arg.partition("=")[0] for arg in args]
if options.count("--serial") > 1:
    sys.exit("ERROR: current companion has multiple --serial values; preserve the multi-phone agent")
if {"--extra-model", "--extra-model-path", "--model-server", "--models-file"}.intersection(options):
    sys.exit("ERROR: the login installer cannot preserve explicit extra-model mappings")
keys = {"--port": "", "--serial": "", "--adb": "", "--model-path": "", "--log-dir": "",
        "--backend": "", "--mlx-python": "", "--mlx-model": ""}
python = args[0] if args else ""
i = 1
while i < len(args):
    key = args[i]
    if key == "--python" and i + 1 < len(args):
        python = args[i + 1]; i += 2; continue
    if key in keys and i + 1 < len(args):
        keys[key] = args[i + 1]; i += 2; continue
    i += 1
backend = sys.argv[2] or keys["--backend"] or "llamacpp"
if backend == "llamacpp" and "--no-extras" not in args:
    sys.exit("ERROR: llama.cpp redeploy requires --no-extras or an explicit extra-model mapping")
print("\n".join([python] + [keys[k] for k in ("--port", "--serial", "--adb", "--model-path",
                                             "--log-dir", "--backend", "--mlx-python", "--mlx-model")]))
PY
) || fail "current companion configuration cannot be redeployed"
plist_lines=("${(@f)plist_values}")
plist_python=${plist_lines[1]:-}
plist_port=${plist_lines[2]:-}
plist_serial=${plist_lines[3]:-}
plist_adb=${plist_lines[4]:-}
plist_model=${plist_lines[5]:-}
plist_log_dir=${plist_lines[6]:-}
plist_backend=${plist_lines[7]:-}
plist_mlx_python=${plist_lines[8]:-}
plist_mlx_model=${plist_lines[9]:-}
python=${python_override:-$plist_python}
if [[ -z $python ]]; then
    for candidate in python3.13 python3.12 python3.11 python3.10; do
        if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import sys; raise SystemExit(sys.version_info < (3, 10))'; then python=$(command -v "$candidate"); break; fi
    done
fi
[[ -n $python ]] || fail "no Python 3.10+ interpreter found; pass --python or install Python 3.10+"
"$python" -c 'import sys; raise SystemExit(sys.version_info < (3, 10))' || fail "Python 3.10 or newer is required: $python"
port=${port_override:-$plist_port}
agent_serial=$plist_serial
[[ -z $serial ]] || agent_serial=$serial
[[ -z $serial_override ]] || agent_serial=$serial_override
agent_adb=$plist_adb
[[ -z $adb ]] || agent_adb=$adb
[[ -z $adb_override ]] || agent_adb=$adb_override
agent_model=$plist_model
[[ -z $model ]] || agent_model=$model
[[ -z $model_override ]] || agent_model=$model_override
agent_log_dir=${log_dir_override:-$plist_log_dir}
agent_backend=${backend_override:-${plist_backend:-llamacpp}}
if [[ $agent_backend == mlx ]]; then
    agent_mlx_python=${mlx_python_override:-$plist_mlx_python}
    agent_mlx_model=${mlx_model_override:-$plist_mlx_model}
    [[ -n $agent_mlx_python && -n $agent_mlx_model ]] || fail "MLX needs --mlx-python and --mlx-model on this host"
    "$python" gpu_link_mlx_stage.py --mlx-python "$agent_mlx_python" --mlx-model "$agent_mlx_model" \
        --runtime-dir "$tree/companion/runtime" || fail "MLX runtime staging failed"
elif [[ $agent_backend == llamacpp ]]; then
    if [[ ! -d "$tree/companion/runtime" ]]; then
        running_tree=$(plutil -extract WorkingDirectory raw -o - "$plist" 2>/dev/null || true)
        if [[ -n $running_tree && -d "$running_tree/runtime" ]]; then
            log "copy companion runtime from the running tree"
            mkdir -p "$tree/companion/runtime" || fail "cannot create runtime directory"
            cp -R "$running_tree/runtime/." "$tree/companion/runtime/" || fail "runtime copy failed"
        fi
    fi
    [[ -d "$tree/companion/runtime" ]] || fail "companion runtime is missing and could not be copied from the current agent"
else
    fail "unknown model backend: $agent_backend"
fi
agent_args=(--python "$python")
[[ -z $port ]] || agent_args+=(--port "$port")
[[ -z $agent_serial ]] || agent_args+=(--serial "$agent_serial")
[[ -z $agent_adb ]] || agent_args+=(--adb "$agent_adb")
if [[ $agent_backend == mlx ]]; then
    agent_args+=(--backend mlx)
else
    [[ -z $agent_model ]] || agent_args+=(--model-path "$agent_model")
fi
[[ -z $agent_log_dir ]] || agent_args+=(--log-dir "$agent_log_dir")
detect_java_home() {
    local candidate detected
    candidate=${JAVA_HOME:-}
    if [[ -n $candidate && -x "$candidate/bin/java" ]] && "$candidate/bin/java" -version 2>&1 | grep -Eq 'version "17([.]|")'; then
        JAVA_HOME=$candidate
        return 0
    fi
    detected=
    if [[ -x /usr/libexec/java_home ]]; then
        detected=$(/usr/libexec/java_home -v 17 2>/dev/null || true)
    fi
    for candidate in "$detected" /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home /usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home /Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home /Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home /Library/Java/JavaVirtualMachines/*17*.jdk/Contents/Home(N); do
        if [[ -n $candidate && -x "$candidate/bin/java" ]] && "$candidate/bin/java" -version 2>&1 | grep -Eq 'version "17([.]|")'; then
            JAVA_HOME=$candidate
            return 0
        fi
    done
    fail "JDK 17 was not found; pass --java-home DIR or install JDK 17"
}

detect_android_sdk() {
    local candidate
    candidate=${ANDROID_SDK_ROOT:-}
    if [[ -n $candidate && -x "$candidate/build-tools/37.0.0/apksigner" ]]; then
        ANDROID_SDK_ROOT=$candidate
        return 0
    fi
    for candidate in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" /opt/homebrew/share/android-commandlinetools /usr/local/share/android-commandlinetools; do
        if [[ -x "$candidate/build-tools/37.0.0/apksigner" ]]; then
            ANDROID_SDK_ROOT=$candidate
            return 0
        fi
    done
    fail "Android SDK build-tools 37.0.0 were not found; pass --android-sdk DIR or install the Android SDK"
}

detect_java_home
detect_android_sdk
export JAVA_HOME ANDROID_SDK_ROOT

log "build and verify APK with host debug keystore"
cd "$tree"
./android/scripts/build-debug-apk.sh || fail "APK build failed"
"$ANDROID_SDK_ROOT/build-tools/37.0.0/apksigner" verify --verbose --print-certs "$tree/android/app/build/outputs/apk/debug/app-debug.apk" || fail "APK signer verification failed"

log "back up app data before install"
backup="$root/$stamp-app-data.tar"
"$adb" -s "$serial" exec-out run-as os.opos.launcher tar -cf - . > "$backup" || fail "app data backup failed: $backup"

log "install APK with adb install -r"
"$adb" -s "$serial" install -r "$tree/android/app/build/outputs/apk/debug/app-debug.apk" || fail "APK install failed"

log "install login agent"
cd "$tree/companion"
logfile="$HOME/Library/Logs/OPOS GPU Link/companion.out.log"
log_probe() {
    "$python" - "$logfile" "${1:-}" <<'PY_LOG'
import os
import shutil
import sys

try:
    with open(sys.argv[1], "rb") as log:
        stat = os.fstat(log.fileno())
        identity = f"{stat.st_dev}:{stat.st_ino}"
        if not sys.argv[2]:
            print(identity, stat.st_size)
        else:
            previous, size = sys.argv[2].split()
            if identity == previous and stat.st_size >= int(size):
                log.seek(int(size))
            shutil.copyfileobj(log, sys.stdout.buffer)
except FileNotFoundError:
    if not sys.argv[2]:
        print("- 0")
PY_LOG
}
install_cursor=$(log_probe)
rollback_armed=1
deployment_complete=0
rollback_agent() {
    local exit_status=$?
    trap - EXIT
    if ((rollback_armed && exit_status != 0 && !deployment_complete)); then
        printf 'ERROR: deployment failed after agent install; reinstalling the previous companion agent\n' >&2
        launchctl bootout "gui/$(id -u)/os.opos.gpulink.companion" >/dev/null 2>&1 || true
        if cp "$previous_plist" "$plist" && launchctl bootstrap "gui/$(id -u)" "$plist"; then
            printf 'Previous companion agent reinstalled from %s\n' "$previous_plist" >&2
        else
            printf 'ERROR: previous companion agent could not be reinstalled from %s\n' "$previous_plist" >&2
        fi
    fi
    exit "$exit_status"
}
trap rollback_agent EXIT
"$python" gpu_link_login_agent.py "${agent_args[@]}" install || fail "login agent install failed"

log "wait for companion readiness"
ready=0
check_companion_errors() {
    fresh_log=$(log_probe "$install_cursor")
    if [[ $fresh_log == *'A model or tool is missing'* ]]; then
        fail "companion log reports a missing model or tool"
    fi
    if [[ $fresh_log == *'USB tools are missing'* ]]; then
        fail "companion log reports missing USB tools"
    fi
}
for ((i=0; i<120; i++)); do
    check_companion_errors
    if [[ $fresh_log == *'Ready for questions on the phone'* ]]; then ready=1; break; fi
    sleep 1
done
((ready)) || fail "readiness text not found in $logfile"
check_companion_errors

if [[ -n $question ]]; then
    log "send smoke question on inner display and confirm answer"
    "$adb" -s "$serial" shell input -d 0 tap 540 900 || fail "could not tap question field on inner display"
    "$adb" -s "$serial" shell input -d 0 text "${question// /%s}" || fail "could not enter smoke question"
    smoke_cursor=$(log_probe)
    "$adb" -s "$serial" shell input -d 0 keyevent 66 || fail "could not submit smoke question"
    answered=0
    for ((i=0; i<120; i++)); do
        check_companion_errors
        if [[ $(log_probe "$smoke_cursor") == *'Answer started'* ]]; then answered=1; break; fi
        sleep 1
    done
    ((answered)) || fail "Answer started not found in $logfile"
fi
check_companion_errors
deployment_complete=1
log "deployment complete"
HOST_SCRIPT
)

remote_args=("$serial" "$adb" "$model" "$smoke_question" "$python_arg" "$port_arg" "$serial_arg" "$adb_arg" "$model_arg" "$log_dir_arg")
if ((dry_run)); then
    printf 'DRY RUN: host commands (SSH not executed)\n'
    printf '  1. git archive --format=tar %s | ssh %s "mkdir -p \\\"$tree\\\" && tar -xf - -C \\\"$tree\\\""\n' "$ref" "$host"
    printf '  host shell: zsh; tree: "$HOME/Library/Application Support/OPOS GPU Link/deployments/$stamp"\n'
    printf '  2. zsh -s -- serial adb model question agent-overrides stamp\n'
    printf '  2. ./android/scripts/build-debug-apk.sh; apksigner verify --verbose --print-certs "$APK"\n'
    printf '  3. %q -s %q exec-out run-as os.opos.launcher tar -cf - . > "$backup"\n' "$adb" "$serial"
    printf '  4. %q -s %q install -r "$APK"\n' "$adb" "$serial"
    if [[ $backend_arg == mlx ]]; then
        printf '  5. "$python" gpu_link_mlx_stage.py --mlx-python "$agent_mlx_python" --mlx-model "$agent_mlx_model" --runtime-dir "$tree/companion/runtime"\n'
        printf '  5. "$python" gpu_link_login_agent.py --backend mlx --python "$python" --port "$port" --serial "$agent_serial" --adb "$agent_adb" --log-dir "$agent_log_dir" install\n'
    else
        printf '  5. "$python" gpu_link_login_agent.py --python "$python" --port "$port" --serial "$agent_serial" --adb "$agent_adb" --model-path "$agent_model" --log-dir "$agent_log_dir" install\n'
    fi
    printf '  6. wait for Ready for questions on the phone in companion.out.log\n'
    if [[ -n $smoke_question ]]; then
        printf '  7. %q -s %q shell input -d 0 ... %q; wait for Answer started\n' "$adb" "$serial" "$smoke_question"
    fi
    while IFS= read -r line; do [[ -n $line ]] && printf '  %s\n' "$line"; done <<< "$host_script"
    exit 0
fi

stamp=$(date +%Y%m%d-%H%M%S)
remote_args+=("$stamp" "$backend_arg" "$mlx_python_arg" "$mlx_model_arg")
ssh_opts=()
[[ -z $ssh_config ]] || ssh_opts=(-F "$ssh_config")
remote_tree='$HOME/Library/Application Support/OPOS GPU Link/deployments/'"$stamp"
git archive --format=tar "$ref" | ssh "${ssh_opts[@]}" "$host" "mkdir -p \"$remote_tree\" && tar -xf - -C \"$remote_tree\"" || {
    printf 'ERROR: local archive transfer failed for ref %s\n' "$ref" >&2
    exit 1
}
# ssh joins arguments into one command line, so quote each one (empty values included).
remote_cmd="${host_env}zsh -s --"
for remote_arg in "${remote_args[@]}"; do remote_cmd+=" $(printf '%q' "$remote_arg")"; done
printf '%s\n' "$host_script" | ssh "${ssh_opts[@]}" "$host" "$remote_cmd" || {
    printf 'ERROR: deploy failed on SSH host %s\n' "$host" >&2
    exit 1
}
