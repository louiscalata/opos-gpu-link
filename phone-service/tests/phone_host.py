# SPDX-License-Identifier: Apache-2.0
"""Skip host-only tests when this checkout lacks the full phone host."""

from importlib.util import find_spec
from unittest import SkipTest


def require_phone_host():
    for name in ("ai_model_pool", "appdoc", "apps", "assist", "muse"):
        if find_spec(f"opos.{name}") is None:
            raise SkipTest("Needs the full OPOS phone host.")
