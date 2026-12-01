# SPDX-License-Identifier: Apache-2.0
from __future__ import annotations

import os
import platform
import sys
from pathlib import Path

FROZEN = bool(getattr(sys, "frozen", False))


def data_dir(source_dir: Path | None = None, *, frozen: bool | None = None) -> Path:
    """Where downloads and logs live. Next to the script when run from source;
    in the user's data folder for a bundle (its own folder is temporary)."""
    env = os.environ.get("OPOS_GPU_LINK_HOME")
    if env:
        return Path(env)
    if frozen is None:
        frozen = FROZEN
    if not frozen:
        return source_dir if source_dir is not None else Path(__file__).resolve().parent
    system = platform.system()
    if system == "Darwin":
        return Path.home() / "Library" / "Application Support" / "OPOS GPU Link"
    if system == "Windows":
        return Path(os.environ.get("LOCALAPPDATA", Path.home())) / "OPOS" / "GPU Link"
    return Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local" / "share")) / "opos-gpu-link"
