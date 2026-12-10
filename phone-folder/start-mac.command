#!/bin/sh
# OPOS GPU Link: double-click once on a Mac (or run "sh start-mac.command").
cd "$(dirname "$0")" || exit 1
for py in /opt/homebrew/bin/python3 /usr/local/bin/python3 python3; do
  if command -v "$py" >/dev/null 2>&1 && "$py" -c 'import sys; sys.exit(sys.version_info < (3,10))' 2>/dev/null; then
    exec "$py" -B companion/gpu_link_phone_setup.py "$@"; fi
done
echo "GPU Link needs Python 3.10 or newer (python.org or Homebrew)."; exit 1
