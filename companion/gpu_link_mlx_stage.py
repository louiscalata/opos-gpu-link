# SPDX-License-Identifier: Apache-2.0
"""Carry an existing MLX environment and local model into a deployment tree."""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

MANIFEST = "mlx-runtime.json"


def _links_outside_cache(root: Path, allowed: Path) -> None:
    """Reject a symlink that resolves outside the model cache.

    A directory listing does not enter a directory symlink, so a link that
    stays inside the cache can hide another link that leaves it.
    """
    pending = [root]
    seen = set()
    while pending:
        current = pending.pop()
        try:
            resolved = current.resolve()
        except OSError as failure:
            raise ValueError("MLX model contains a link outside its model cache") from failure
        if resolved in seen:
            continue
        seen.add(resolved)
        try:
            entries = list(current.iterdir())
        except OSError as failure:
            raise ValueError("MLX model contains a link outside its model cache") from failure
        for path in entries:
            if path.is_symlink():
                try:
                    target = path.resolve()
                except OSError as failure:
                    raise ValueError("MLX model contains a link outside its model cache") from failure
                if not target.is_relative_to(allowed):
                    raise ValueError("MLX model contains a link outside its model cache")
                if path.is_dir():
                    pending.append(path)
            elif path.is_dir():
                pending.append(path)


def _copy_tree(source: Path, target: Path, *, follow_links: bool = False) -> None:
    if sys.platform == "darwin":
        copy = subprocess.run(["/bin/cp", "-cRL" if follow_links else "-cR", str(source), str(target)],
                              stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, check=False)
        if copy.returncode == 0:
            return
        if target.exists():
            shutil.rmtree(target)
    shutil.copytree(source, target, symlinks=not follow_links)


def staged_paths(runtime_dir: Path) -> tuple[Path, Path] | None:
    runtime_dir = Path(runtime_dir)
    try:
        manifest = json.loads((runtime_dir / MANIFEST).read_text())
        paths = [Path(manifest[name]) for name in ("python", "model")]
    except (OSError, ValueError, KeyError, TypeError):
        return None
    if (paths[0].parts[:2] != ("mlx-venv", "bin") or len(paths[0].parts) != 3
            or paths[1].parts[:1] != ("mlx-models",) or len(paths[1].parts) != 2):
        return None
    python, model = (runtime_dir / path for path in paths)
    return (python, model) if python.is_file() and model.is_dir() else None


def stage_mlx_runtime(mlx_python: Path, mlx_model: Path, runtime_dir: Path, *,
                      replace: bool = False) -> tuple[Path, Path]:
    mlx_python = Path(mlx_python).expanduser().absolute()
    venv = mlx_python.parent.parent.resolve()
    model = Path(mlx_model).expanduser().resolve()
    runtime_dir = Path(runtime_dir).expanduser().absolute()
    if (mlx_python.parent.name != "bin" or not (venv / "pyvenv.cfg").is_file()
            or not mlx_python.is_file() or not os.access(mlx_python, os.X_OK)):
        raise ValueError("--mlx-python must be an executable in a local virtual environment")
    if not model.is_dir():
        raise ValueError("--mlx-model must be a local model directory")
    allowed_links = model.parent.parent if model.parent.name == "snapshots" else model
    _links_outside_cache(model, allowed_links)
    target_venv = runtime_dir / "mlx-venv"
    target_model = runtime_dir / "mlx-models" / model.name
    manifest_path = runtime_dir / MANIFEST
    existing = staged_paths(runtime_dir)
    if (target_venv.exists() or target_model.exists() or manifest_path.exists()) and not (replace and existing):
        raise ValueError("MLX runtime is already staged in this deployment")
    if target_model.exists() and (existing is None or target_model != existing[1]):
        raise ValueError("destination model directory already exists")
    if runtime_dir.resolve().is_relative_to(venv) or runtime_dir.resolve().is_relative_to(model):
        raise ValueError("deployment runtime cannot be inside an MLX source directory")
    runtime_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".mlx-stage-", dir=runtime_dir) as temp:
        staged = Path(temp)
        _copy_tree(venv, staged / "mlx-venv")
        _copy_tree(model, staged / "model", follow_links=True)
        result = target_venv / "bin" / mlx_python.name, target_model
        manifest = {"python": str(result[0].relative_to(runtime_dir)),
                    "model": str(result[1].relative_to(runtime_dir))}
        (staged / MANIFEST).write_text(json.dumps(manifest, sort_keys=True) + "\n")
        target_model.parent.mkdir(parents=True, exist_ok=True)
        moved, backups = [], []
        try:
            if existing is not None:
                for index, old in enumerate((target_venv, existing[1], manifest_path)):
                    backup = staged / f"old-{index}"
                    old.replace(backup)
                    backups.append((backup, old))
            for source, target in ((staged / "mlx-venv", target_venv),
                                   (staged / "model", target_model),
                                   (staged / MANIFEST, manifest_path)):
                source.replace(target)
                moved.append(target)
        except OSError:
            for target in reversed(moved):
                if target.is_dir():
                    shutil.rmtree(target)
                else:
                    target.unlink()
            for backup, old in reversed(backups):
                backup.replace(old)
            raise
    return result


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mlx-python", type=Path, required=True)
    parser.add_argument("--mlx-model", type=Path, required=True)
    parser.add_argument("--runtime-dir", type=Path, required=True)
    parser.add_argument("--replace", action="store_true", help="replace a complete staged MLX runtime")
    args = parser.parse_args(argv)
    stage_mlx_runtime(args.mlx_python, args.mlx_model, args.runtime_dir, replace=args.replace)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
