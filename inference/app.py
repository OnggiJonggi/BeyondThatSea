"""BeyondThatSea의 단일 L4 추론 서비스. 로컬 실행기는 run.py와 dev.py를 사용한다."""

import subprocess
import time
from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import Any
from urllib.request import urlopen

import modal

AsgiMessage = dict[str, Any]
AsgiReceive = Callable[[], Awaitable[AsgiMessage]]
AsgiSend = Callable[[AsgiMessage], Awaitable[None]]
AsgiApp = Callable[[AsgiMessage, AsgiReceive, AsgiSend], Awaitable[None]]

APP_NAME = "beyond-that-sea-gpt-oss"
MODEL = "openai/gpt-oss-20b"
REVISION = "6cee5e81ee83917806bbde320786a8fb61efebee"
CACHE = "/models"
MODEL_DIR = f"{CACHE}/{REVISION}"
PORT = 8000
ENGINE_STARTUP_TIMEOUT_SECONDS = 480

app = modal.App(APP_NAME)
weights = modal.Volume.from_name("beyond-that-sea-gpt-oss-20b", create_if_missing=True)
downloader = modal.Image.debian_slim(python_version="3.12").pip_install(
    "huggingface_hub==1.4.1"
)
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
def prepare() -> str:
    """중복 가중치를 제외하고 CPU에서 한 번만 모델을 받는다."""
    from huggingface_hub import snapshot_download

    ready_marker = Path(MODEL_DIR, ".ready")
    if ready_marker.is_file():
        return "cached"
    snapshot_download(
        repo_id=MODEL,
        revision=REVISION,
        local_dir=MODEL_DIR,
        ignore_patterns=["original/*", "metal/*"],
    )
    ready_marker.touch()
    weights.commit()
    return "downloaded"


@app.function(image=downloader, max_containers=1, scaledown_window=5)
@modal.asgi_app(requires_proxy_auth=True)
def ready() -> AsgiApp:
    """L4를 기동하지 않고 새 프록시 토큰의 유효성을 확인한다."""

    async def probe(
        scope: AsgiMessage, receive: AsgiReceive, send: AsgiSend
    ) -> None:
        if scope["type"] == "http":
            await send({"type": "http.response.start", "status": 204, "headers": []})
            await send({"type": "http.response.body", "body": b""})
        elif scope["type"] == "lifespan":
            await receive()
            await send({"type": "lifespan.startup.complete"})
            await receive()
            await send({"type": "lifespan.shutdown.complete"})

    return probe


def wait_for_engine(process: subprocess.Popen[bytes]) -> None:
    deadline = time.monotonic() + ENGINE_STARTUP_TIMEOUT_SECONDS
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"vLLM exited with code {process.returncode}")
        try:
            with urlopen(f"http://127.0.0.1:{PORT}/health", timeout=2) as response:
                if response.status == 200:
                    return
        except OSError:
            # vLLM이 포트를 열기 전까지는 연결 실패가 정상이다.
            pass
        time.sleep(1)
    raise TimeoutError("vLLM was not ready for the GPU snapshot")


@app.cls(
    image=engine,
    enable_memory_snapshot=True,
    experimental_options={"enable_gpu_snapshot": True},
    gpu="L4",
    volumes={CACHE: weights},
    min_containers=0,
    max_containers=1,
    scaledown_window=60,
    timeout=600,
)
@modal.concurrent(max_inputs=4)
class Inference:
    @modal.enter(snap=True)
    def start_engine(self) -> None:
        self.process = subprocess.Popen(
            [
                "vllm",
                "serve",
                MODEL_DIR,
                "--served-model-name",
                MODEL,
                "--host",
                "0.0.0.0",
                "--port",
                str(PORT),
                "--max-model-len",
                "16384",
                "--max-num-seqs",
                "4",
                "--gpu-memory-utilization",
                "0.90",
                "--enforce-eager",
            ]
        )
        # 모델 초기화가 끝나야 복원 직후 요청을 처리할 수 있는 스냅샷이 생성된다.
        wait_for_engine(self.process)

    @modal.web_server(
        PORT, startup_timeout=ENGINE_STARTUP_TIMEOUT_SECONDS, requires_proxy_auth=True
    )
    def serve(self) -> None:
        """초기화 또는 복원 단계에서 이미 시작된 서버를 노출한다."""
