# Third-party components

The source in this repository is Apache-2.0 (see `LICENSE` and `NOTICE`).
Some files and the release downloads include work by others under their own terms.

## In this repository

- **Fonts** in `android/app/src/main/res/font/`: Source Serif 4 (Adobe), Inter (The Inter Project Authors), Newsreader, JetBrains Mono, Noto Serif, Liberation Mono, OpenDyslexic, and Atkinson Hyperlegible, all under the SIL Open Font License 1.1. See the [font sources and license locations](android/third_party/fonts/SOURCES.md).
- **Potion Base 8M** by Minish Lab (MIT), distributed with the Android app as row-wise int8 weights and a WordPiece vocabulary. See the [model card](https://huggingface.co/minishlab/potion-base-8M) and [bundled license](android/app/src/main/assets/embed/LICENSE.txt).

Recreate the weights and vocabulary with `python tools/make_potion_asset.py model.safetensors vocab.txt android/app/src/main/assets/embed` in an environment with NumPy. The script verifies the upstream inputs and generated weights by SHA-256.

## In the one-file computer apps (release downloads and local builds)

The PyInstaller build includes:

- **Python** runtime (PSF License).
- **PyInstaller** bootloader (GPL-2.0 with the bootloader exception, which allows distribution under any license).
- **llama.cpp** / `llama-server` (MIT), from the official ggml-org releases, pinned by SHA-256 in `companion/gpu_link_pins.py`. The Intel-Mac build carries a no-AVX Vulkan build with MoltenVK and the Khronos Vulkan loader (Apache-2.0).
- **NVIDIA CUDA runtime** libraries on Linux and Windows (redistributed as shipped in the llama.cpp CUDA release archives, under the NVIDIA CUDA Toolkit EULA).

`adb` is not bundled. Install Google's Android SDK Platform-Tools yourself; they are under Google's own terms.

No model weights are bundled. Models you download or point the app at keep their own licenses.
