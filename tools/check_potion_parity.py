"""Compare the Java Potion embedder to local model2vec reference vectors."""

import argparse
import base64
import json
import os
import subprocess
import unicodedata
from pathlib import Path

import numpy as np

ANDROID = Path(__file__).resolve().parent.parent / "android"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path, help="JSON containing sentences and vectors")
    parser.add_argument("--assets", type=Path, default=ANDROID / "app/src/main/assets")
    parser.add_argument("--reference-strips-accents", action="store_true",
                        help="strip accents from inputs to match the reference tokenizer")
    args = parser.parse_args()
    embed = args.assets / "embed"
    if not all((embed / name).is_file() for name in ("potion-base-8M-int8.bin", "vocab.txt")):
        print("SKIP: Potion assets are absent")
        return

    reference = json.loads(args.reference.read_text(encoding="utf-8"))
    sentences = reference["sentences"]
    if args.reference_strips_accents:
        sentences = [
            "".join(char for char in unicodedata.normalize("NFD", sentence)
                    if unicodedata.category(char) != "Mn")
            for sentence in sentences
        ]
    expected = np.array(reference["vectors"], dtype=np.float64)
    payload = "".join(base64.b64encode(text.encode()).decode("ascii") + "\n" for text in sentences)
    run = subprocess.run(
        [Path(os.environ["JAVA_HOME"]) / "bin/java", "-cp", ANDROID / ".build-tmp/host-tests",
         "os.opos.launcher.PotionParityProbe", args.assets],
        input=payload, text=True, stdout=subprocess.PIPE, check=True,
    )
    actual = np.array([json.loads(line) for line in run.stdout.splitlines()], dtype=np.float64)
    if actual.shape != expected.shape or actual.shape != (len(sentences), 256):
        raise SystemExit("Unexpected vector shape")
    if not np.all(np.isfinite(actual)) or not np.all(np.isfinite(expected)):
        raise SystemExit("Non-finite vector")
    actual_norms = np.linalg.norm(actual, axis=1)
    expected_norms = np.linalg.norm(expected, axis=1)
    nonzero = expected_norms > 0
    if not np.any(nonzero) or not np.array_equal(actual_norms > 0, nonzero):
        raise SystemExit("Unexpected zero-vector results")
    cosine = (actual[nonzero] * expected[nonzero]).sum(axis=1) / (
        actual_norms[nonzero] * expected_norms[nonzero]
    )
    print(f"{len(sentences)} sentences ({np.count_nonzero(~nonzero)} zero): "
          f"min cosine {cosine.min():.9f}, max abs diff {np.abs(actual - expected).max():.9f}")
    if cosine.min() < 0.999:
        index = np.flatnonzero(nonzero)[cosine.argmin()]
        raise SystemExit(f"Cosine below 0.999 for reference sentence {index + 1}")


if __name__ == "__main__":
    main()
