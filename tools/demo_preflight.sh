#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

usage() {
    cat <<'USAGE'
Usage: tools/demo_preflight.sh [--ssh HOST] [--ssh-config FILE] [--adb PATH]
                               [--build-commit SHA --apk-sha256 SHA256]
                               [--allow-port PORTS] [--completion-seconds N] [--second-model PATH]
                               [--day] [--serial SERIAL] [--expect-font SERIAL=SCALE] [--ask]

Run locally on the Mac, or stream the checker over SSH from this checkout.
Provide a trusted host-signed APK digest and its source commit for build checks.
PORTS is a comma-separated list of reviewed, unrelated listeners.
--day skips external network probes and requires an open lid and phone DND.
Repeat --serial for two phones. --ask sends one short question on the first phone.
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
day=
extra=()
while (($#)); do
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --day) day=1; extra+=("$1"); shift ;;
        --ask) extra+=("$1"); shift ;;
        --serial|--expect-font)
            (($# >= 2)) || { usage >&2; exit 2; }
            extra+=("$1" "$2"); shift 2 ;;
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
main=
if [[ -z $day ]]; then
    remote_name=github
    git -C "$directory" remote get-url github >/dev/null 2>&1 || remote_name=origin
    main=$(GIT_TERMINAL_PROMPT=0 git -C "$directory" \
        -c http.lowSpeedLimit=1 -c http.lowSpeedTime=8 \
        ls-remote --exit-code "$remote_name" refs/heads/main 2>/dev/null) || main=
    main=${main%%$'\t'*}
fi
args=("$main" "$commit" "$digest" "$adb" "$allowed" "$seconds" "$second_model" ${extra[@]+"${extra[@]}"})
if [[ -z $host ]]; then
    exec python3 -B "$directory/demo_preflight.py" "${args[@]}"
fi

ssh_args=(-o BatchMode=yes -o ConnectTimeout=8)
[[ -z $config ]] || ssh_args+=(-F "$config")
remote='python3 -B -'
# POSIX quoting for arguments interpreted by the remote login shell.
quote="'"
escaped_quote="'\\''"
for arg in "${args[@]}"; do
    remote+=" '${arg//$quote/$escaped_quote}'"
done
# Send the checker and its helper modules together without requiring a remote checkout.
bundle=$(python3 - "$directory" <<'PYTHON'
import sys
from pathlib import Path

directory = Path(sys.argv[1])
print("import sys, types")
for name in ("show_preflight", "demo_smoke"):
    source = (directory / f"{name}.py").read_text()
    print(f"module = sys.modules[{name!r}] = types.ModuleType({name!r})")
    print(f"exec(compile({source!r}, {name + '.py'!r}, 'exec'), module.__dict__)")
print((directory / "demo_preflight.py").read_text())
PYTHON
)
status=0
ssh "${ssh_args[@]}" -- "$host" "$remote" <<< "$bundle" || status=$?
if ((status == 255)); then
    printf '%s\n' 'FAIL  SSH  Check the host alias, SSH config and Mac login.' 'NOT READY (0 WARN)'
    exit 1
fi
exit "$status"
