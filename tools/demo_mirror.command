#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
directory=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd) || exit 1
case ${1:-} in
    --stop|--status|-h|--help) ;;
    *)
        # Galaxy Z Flip6 on the left and Galaxy Z Fold 8 on the right.
        set -- --model SM-F741U1 --model SM-F971U "$@"
        ;;
esac
"$directory/demo_mirror.sh" "$@"
status=$?
if ((status)); then
    printf '\nPress Return to close.\n'
    read -r _
fi
exit "$status"
