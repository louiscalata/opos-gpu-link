# SPDX-License-Identifier: Apache-2.0
"""Start the managed MLX server with a bounded allocator budget."""

from __future__ import annotations

from importlib import import_module

import mlx.core as mx


def configure_allocator():
    info = mx.device_info()
    total = info.get("memory_size")
    recommended = info.get("max_recommended_working_set_size")
    if not isinstance(total, int) or not isinstance(recommended, int) or total <= 0 or recommended <= 0:
        raise RuntimeError("MLX device memory limits are unavailable")
    budget = min(12 * 1024**3, total // 4, recommended)
    cache = min(512 * 1024**2, budget // 16)
    utils = import_module("mlx_lm.utils")
    generate = import_module("mlx_lm.generate")
    server = import_module("mlx_lm.server")
    original = getattr(utils, "maybe_set_recommended_wired_limit", None)
    if (not callable(original)
            or getattr(generate, "maybe_set_recommended_wired_limit", None) is not original
            or getattr(server, "maybe_set_recommended_wired_limit", None) is not original):
        raise RuntimeError("MLX wired-limit hook changed")
    mx.set_memory_limit(budget)
    mx.set_cache_limit(cache)
    mx.set_wired_limit(budget)

    def bounded_wired_limit():
        return mx.set_wired_limit(budget)

    utils.maybe_set_recommended_wired_limit = bounded_wired_limit
    generate.maybe_set_recommended_wired_limit = bounded_wired_limit
    server.maybe_set_recommended_wired_limit = bounded_wired_limit
    return server


if __name__ == "__main__":
    configure_allocator().main()
