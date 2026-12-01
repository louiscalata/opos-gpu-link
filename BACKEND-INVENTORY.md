# Model backend inventory

Baseline `49c2c14` on companion/multi-phone.

| Location | llama.cpp dependencies |
| --- | --- |
| [Launcher](companion/gpu_link_autosetup.py#L1238) | Selects platform, architecture and GPU archives, including CUDA dependencies, Vulkan, Metal, CPU and the Intel Mac no-AVX build. Checks `OPOS_LLAMA_SERVER`, runtime tree, bundled binaries/archives and PATH. Configures library paths, probes `--version` and `--list-devices`, and selects a Vulkan device when needed. |
| [Launcher model selection](companion/gpu_link_autosetup.py#L761) | Scans GGUF caches and explicit paths, rejects auxiliary/embedding/draft GGUFs, derives display labels, verifies pinned models, budgets model sizes, and plans additional lanes. Uses pinned smaller GGUFs for CPU and recovery. |
| [Launcher command](companion/gpu_link_autosetup.py#L1909) | Uses `-m`, loopback host, selected port, `-ngl`, context, alias, `-np`, Jinja, private bearer-key file, localhost CORS, disabled web UI and slots route, and bounded logging. RX 580 disables flash attention and GPU KV offload. Startup polls `GET /health`. GPU verification parses offload logs and checks memory, then tests nonstreaming chat and can relaunch on CPU. |
| [Generation defaults](companion/gpu_link_gen.py#L68) | Translates bounded sampling settings into llama-server flags. The `n_predict` setting becomes `-n` at launch. Chat requests cap output with OpenAI `max_tokens` where needed. Model templates and end tokens come from GGUF metadata. |
| [Companion readiness](companion/opos_gpu_link.py#L761) | Reconnect probes `/health`. Stale failure recovery also requires `{"status":"ok"}` and a matching model from `/v1/models`, including llama.cpp's legacy response fields and GGUF filename matching. Preflight requires a matching SSE completion and DONE. |
| [Chat worker](companion/gpu_link_worker.py#L621) | Streams `/v1/chat/completions`, passing sampling, reasoning effort, usage options and an assistant prefix for continuation. Stops by shutting down the request socket. Multi-phone turns impose a token budget. |
| [Health tool](companion/gpu_link_health.py#L285) | Watchdog uses bounded loopback health probes and validates owned process records and ports. Preflight launches local models and checks nonstreaming chat, memory and output quality. The standalone watcher cannot replay a stale temporary key-file path. |
| [Runtime recovery](companion/gpu_link_autosetup.py#L2813) | Watchdog replays a recorded command with a fresh temporary key file, confirms readiness, adopts only the owned replacement, and can swap a bad lane to a known catalog model. Watchdog slots refer to owned process/port records. |
| [Validator](companion/gpu_link_validate.py#L268) | Can launch its own local binary and GGUF with a temporary credential. The external route uses OpenAI chat. Optional scoring uses a separate GGUF and `llama-perplexity`. |
| [Discovery](companion/gpu_link_discover.py#L18) | Reports llama-server on PATH, identifies server headers and lists models via bounded GETs. External OpenAI-compatible discovery remains independent of owned server launch. |
| [Crash harness](companion/gpu_link_crash_e2e.py#L48) | Checks `/health`, kills only its owned child, and verifies restart or reacquisition. The detached harness identifies direct children by the llama-server command. |
| [Login agent](companion/gpu_link_login_agent.py#L37) | Invokes autosetup offline and keeps model server children in the launchd job group so launchd can clean them up. |
| [Pins](companion/gpu_link_pins.py#L4) and [bundling](companion/build_bundle.py#L62) | Pin release b12682 archives by hash and size, plus model artifacts and Intel Mac no-AVX Vulkan/MoltenVK build a91eab6. Bundle can unpack a binary tree or carry archives for offline installation. [Packager](companion/pack_noavx_vulkan.py) stages dylibs and writes the Intel runtime pin. [Deployment helper](tools/demo-deploy.sh#L68) copies the existing runtime tree forward. |
| [Output judge](companion/gpu_link_salad.py#L27) | Optional separate llama-perplexity process and pinned SmolLM2 GGUF. |

Production generation does not call native `/completion`, `/props` or
`/slots`, or supply `cache_prompt` or a llama.cpp slot ID. The launcher sets
two parallel slots but disables the slots HTTP route. The `/completion`
reference in the companion tests checks models-route derivation.
