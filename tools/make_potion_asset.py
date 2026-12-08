"""Rebuild the bundled Potion asset with Python and NumPy."""

import argparse
import hashlib
import json
import struct
from pathlib import Path

import numpy as np

MODEL_SHA256 = "f65d0f325faadc1e121c319e2faa41170d3fa07d8c89abd48ca5358d9a223de2"
VOCAB_SHA256 = "1394523a67ddd404a825428018c0582a6998bcfa044ecbcbf1f4d71adb94c61c"
ASSET_SHA256 = "e4d8345ccddd9be5969eb20abbefb6c5e7fc721ba42da3bf7ffa10487715c6db"
ROWS, DIMS = 29_528, 256


def verify(data, expected, label):
    actual = hashlib.sha256(data).hexdigest()
    if actual != expected:
        raise SystemExit(f"{label}: expected SHA-256 {expected}, got {actual}")


def make_asset(model_path, vocab_path, output):
    model = model_path.read_bytes()
    vocab = vocab_path.read_bytes()
    verify(model, MODEL_SHA256, model_path.name)
    verify(vocab, VOCAB_SHA256, vocab_path.name)

    header_size, = struct.unpack_from("<Q", model)
    data_start = 8 + header_size
    tensor = json.loads(model[8:data_start])["embeddings"]
    expected_bytes = ROWS * DIMS * 4
    if (tensor["dtype"] != "F32" or tensor["shape"] != [ROWS, DIMS]
            or tensor["data_offsets"] != [0, expected_bytes]
            or len(model) - data_start != expected_bytes):
        raise SystemExit("Unexpected Potion tensor format")

    embeddings = np.frombuffer(model, dtype="<f4", offset=data_start).reshape(ROWS, DIMS)
    scales = np.max(np.abs(embeddings), axis=1) / np.float32(127)
    scales[scales == 0] = 1
    weights = np.rint(embeddings / scales[:, None]).clip(-127, 127).astype("i1")
    asset = struct.pack("<ii", ROWS, DIMS) + scales.astype("<f4").tobytes() + weights.tobytes()
    verify(asset, ASSET_SHA256, "quantized asset")

    output.mkdir(parents=True, exist_ok=True)
    (output / "potion-base-8M-int8.bin").write_bytes(asset)
    (output / "vocab.txt").write_bytes(vocab)
    print(f"Potion int8 SHA-256 {ASSET_SHA256}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path, help="pinned model.safetensors")
    parser.add_argument("vocab", type=Path, help="pinned vocab.txt")
    parser.add_argument("output", type=Path, help="output directory for the two assets")
    args = parser.parse_args()
    make_asset(args.model, args.vocab, args.output)


if __name__ == "__main__":
    main()
