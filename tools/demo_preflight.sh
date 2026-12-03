#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

usage() {
    cat <<'USAGE'
Usage: tools/demo_preflight.sh [--ssh HOST] [--ssh-config FILE] [--adb PATH]
                               [--build-commit SHA --apk-sha256 SHA256]
                               [--allow-port PORTS] [--completion-seconds N] [--second-model PATH]

Run locally on the Mac, or stream the checker over SSH from this checkout.
Provide a trusted host-signed APK digest and its source commit for build checks.
PORTS is a comma-separated list of reviewed, unrelated listeners.
USAGE
}

directory=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
host=
config=${DEMO_SSH_CONFIG:-}
adb=${ADB:-}
commit=${DEMO_BUILD_COMMIT:-}
digest=${DEMO_APK_SHA256:-}
allowed=
seconds=12
second_model=
while (($#)); do
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --ssh|--ssh-config|--adb|--build-commit|--apk-sha256|--allow-port|--completion-seconds|--second-model)
            (($# >= 2)) || { usage >&2; exit 2; }
            case "$1" in
                --ssh) host=$2 ;;
                --ssh-config) config=$2 ;;
                --adb) adb=$2 ;;
                --build-commit) commit=$2 ;;
                --apk-sha256) digest=$2 ;;
                --allow-port) allowed=$2 ;;
                --completion-seconds) seconds=$2 ;;
                --second-model) second_model=$2 ;;
            esac
            shift 2 ;;
        *) usage >&2; exit 2 ;;
    esac
done

# Query the remote ref without changing the checkout. A stale local ref cannot pass.
main=$(GIT_TERMINAL_PROMPT=0 git -C "$directory" \
    -c http.lowSpeedLimit=1 -c http.lowSpeedTime=8 \
    ls-remote --exit-code github refs/heads/main 2>/dev/null) || main=
main=${main%%$'\t'*}
args=("$main" "$commit" "$digest" "$adb" "$allowed" "$seconds" "$second_model")
if [[ -z $host ]]; then
    exec python3 -B "$directory/demo_preflight.py" "${args[@]}"
fi

ssh_args=(-o BatchMode=yes -o ConnectTimeout=8)
[[ -z $config ]] || ssh_args+=(-F "$config")
remote='python3 -B -'
# POSIX quoting for arguments interpreted by the remote login shell.
for arg in "${args[@]}"; do
    remote+=" '${arg//\'/\'\\\'\'}'"
done
status=0
ssh "${ssh_args[@]}" -- "$host" "$remote" < "$directory/demo_preflight.py" || status=$?
if ((status == 255)); then
    printf '%s\n' 'FAIL  SSH  Check the host alias, SSH config and Mac login.' 'NOT READY'
    exit 1
fi
exit "$status"
