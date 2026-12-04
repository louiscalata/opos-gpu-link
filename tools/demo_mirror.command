#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
directory=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd) || exit 1
"$directory/demo_mirror.sh"
status=$?
if ((status)); then
    printf '\nPress Return to close.\n'
    read -r _
fi
exit "$status"
