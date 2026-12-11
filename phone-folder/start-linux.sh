#!/bin/sh
# OPOS GPU Link: run once on a Linux computer ("sh start-linux.sh" in a terminal opened in this folder).
cd "$(dirname "$0")" || exit 1
for py in python3 python3.13 python3.12 python3.11 python3.10; do
  if command -v "$py" >/dev/null 2>&1 && "$py" -c 'import sys; sys.exit(sys.version_info < (3,10))' 2>/dev/null; then
    exec "$py" -B companion/gpu_link_phone_setup.py "$@"; fi
done
echo "GPU Link needs Python 3.10 or newer (for example: sudo apt install python3)."; exit 1
