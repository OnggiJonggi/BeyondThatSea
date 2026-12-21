"""BeyondThatSea의 단일 L4 추론 서비스. 실행 진입점은 run.py."""

import subprocess
from pathlib import Path

import modal

MODEL = "openai/gpt-oss-20b"
REVISION = "6cee5e81ee83917806bbde320786a8fb61efebee"
CACHE = "/models"
MODEL_DIR = f"{CACHE}/{REVISION}"
PORT = 8000

app = modal.App("beyond-that-sea-gpt-oss")
weights = modal.Volume.from_name("beyond-that-sea-gpt-oss-20b", create_if_missing=True)
downloader = modal.Image.debian_slim(python_version="3.12").pip_install("huggingface_hub==1.4.1")
# vllm/vllm-openai:v0.27.1 (linux/amd64)
engine = (
    modal.Image.from_registry(
        "vllm/vllm-openai@sha256:c2f3b1b964e47809b722b5e75b61b1e7b39a50f70388cf2bf2418f16a9f31da2",
        add_python="3.12",
    )
    .entrypoint([])
    .env({"HF_HUB_OFFLINE": "1", "VLLM_NO_USAGE_STATS": "1"})
)


@app.function(image=downloader, volumes={CACHE: weights}, timeout=1200)
def prepare():
    """중복 가중치를 제외하고 CPU에서 한 번만 모델을 받는다."""
    from huggingface_hub import snapshot_download

    ready = Path(MODEL_DIR, ".ready")
    if ready.is_file():
        return "cached"
    snapshot_download(
        repo_id=MODEL,
        revision=REVISION,
        local_dir=MODEL_DIR,
        ignore_patterns=["original/*", "metal/*"],
    )
    ready.touch()
    weights.commit()
    return "downloaded"


@app.function(image=downloader, max_containers=1, scaledown_window=5)
@modal.asgi_app(requires_proxy_auth=True)
def ready():
    """Check newly issued proxy credentials without starting an L4."""
    async def probe(scope, receive, send):
        if scope["type"] == "http":
            await send({"type": "http.response.start", "status": 204, "headers": []})
            await send({"type": "http.response.body", "body": b""})
        elif scope["type"] == "lifespan":
            await receive()
            await send({"type": "lifespan.startup.complete"})
            await receive()
            await send({"type": "lifespan.shutdown.complete"})

    return probe


@app.function(
    image=engine,
    gpu="L4",
    volumes={CACHE: weights},
    min_containers=0,
    max_containers=1,
    scaledown_window=60,
    timeout=600,
)
@modal.concurrent(max_inputs=4)
@modal.web_server(PORT, startup_timeout=480, requires_proxy_auth=True)
def serve():
    subprocess.Popen([
        "vllm", "serve", MODEL_DIR,
        "--served-model-name", MODEL,
        "--host", "0.0.0.0", "--port", str(PORT),
        "--max-model-len", "16384",
        "--max-num-seqs", "4",
        "--gpu-memory-utilization", "0.90",
        "--enforce-eager",
    ])
