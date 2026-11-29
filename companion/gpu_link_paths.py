# SPDX-License-Identifier: Apache-2.0
"""Select the companion's data folder for source and bundled runs."""

import os
import platform
from pathlib import Path


def data_dir(source_dir: Path, *, frozen: bool) -> Path:
    env = os.environ.get("OPOS_GPU_LINK_HOME")
    if env:
        return Path(env)
    if not frozen:
        return source_dir
    system = platform.system()
    if system == "Darwin":
        return Path.home() / "Library" / "Application Support" / "OPOS GPU Link"
    if system == "Windows":
        return Path(os.environ.get("LOCALAPPDATA", Path.home())) / "OPOS" / "GPU Link"
    return Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local" / "share")) / "opos-gpu-link"
