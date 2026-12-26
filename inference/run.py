"""로컬 Spring 앱을 배포된 Modal 앱에 연결한다."""

import argparse
import os
import socket
import subprocess
import time
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import Protocol
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4

import modal

from app import APP_NAME


class ProxyToken(Protocol):
    token_id: str
    token_secret: str

ROOT = Path(__file__).resolve().parents[1]
LOCAL_URL = "http://127.0.0.1:8080"
ENVIRONMENT = os.environ.get("MODAL_ENVIRONMENT", "main")

# Modal은 배포된 앱에서만 스냅샷을 생성하므로 기존 배포를 참조한다.
prepare = modal.Function.from_name(APP_NAME, "prepare", environment_name=ENVIRONMENT)
ready = modal.Function.from_name(APP_NAME, "ready", environment_name=ENVIRONMENT)
serve = modal.Cls.from_name(APP_NAME, "Inference", environment_name=ENVIRONMENT)().serve


def deployment_id() -> str:
    try:
        return modal.App.lookup(APP_NAME, environment_name=ENVIRONMENT).app_id
    except modal.exception.NotFoundError as error:
        raise SystemExit(
            f"Deploy first: python -m modal deploy --env {ENVIRONMENT} inference/app.py"
        ) from error


def proxy_request(url: str, token: ProxyToken) -> Request:
    return Request(
        url, headers={"Modal-Key": token.token_id, "Modal-Secret": token.token_secret}
    )


def check_proxy(token: ProxyToken) -> None:
    request = proxy_request(ready.get_web_url(), token)
    for attempt in range(10):
        try:
            with urlopen(request, timeout=30) as result:
                if result.status != 204:
                    raise RuntimeError("Unexpected proxy probe response.")
                print("Modal proxy ready.", flush=True)
                return
        except HTTPError as error:
            if error.code != 401 or attempt == 9:
                raise
            print("Waiting for Modal proxy credentials...", flush=True)
            time.sleep(3)


def wait_for_spring(server: subprocess.Popen[bytes]) -> None:
    for _ in range(90):
        if server.poll() is not None:
            raise RuntimeError("Spring Boot failed to start.")
        try:
            with urlopen(LOCAL_URL + "/actuator/health", timeout=1):
                return
        except (URLError, TimeoutError):
            time.sleep(0.5)
    raise TimeoutError("Spring Boot startup timed out.")


@contextmanager
def spring_server(
    jar: Path, url: str
) -> Iterator[tuple[subprocess.Popen[bytes], ProxyToken]]:
    tokens = modal.Workspace.from_context().proxy_tokens
    name = f"beyond-that-sea-{uuid4().hex[:8]}"
    print(f"Temporary proxy token name: {name}", flush=True)
    token = tokens.create(name=name)
    try:
        # RBAC 환경에서는 새 토큰에 허용된 환경이 없으므로 현재 환경만 허용한다.
        if any(
            item.token_id == token.token_id and item.scoped for item in tokens.list()
        ):
            tokens.allow(token.token_id, ENVIRONMENT)
        check_proxy(token)
        # 토큰이 디스크나 브라우저에 노출되지 않도록 Java 프로세스의 환경 변수로만 전달한다.
        env = dict(
            os.environ,
            MODAL_BASE_URL=url,
            MODAL_KEY=token.token_id,
            MODAL_SECRET=token.token_secret,
        )
        server = subprocess.Popen(
            ["java", "-jar", str(jar), "--server.port=8080"],
            cwd=ROOT,
            env=env,
            stdin=subprocess.DEVNULL,
        )
        try:
            wait_for_spring(server)
            yield server, token
        finally:
            if server.poll() is None:
                server.terminate()
                try:
                    server.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait()
    finally:
        tokens.delete(token.token_id)
        print("Temporary proxy token deleted.", flush=True)


def executable_jar() -> Path:
    jars = [
        path
        for path in (ROOT / "build/libs").glob("BeyondThatSea-*.jar")
        if not path.name.endswith("-plain.jar")
    ]
    if len(jars) != 1:
        raise SystemExit("Build a single executable JAR first: gradlew clean bootJar")
    with socket.socket() as probe:
        if probe.connect_ex(("127.0.0.1", 8080)) == 0:
            raise SystemExit("Port 8080 is in use. Stop the local server first.")
    return jars[0]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--check",
        action="store_true",
        help="Run a two-turn GPU-backed browser test with a sample CSV and exit.",
    )
    args = parser.parse_args()
    jar = executable_jar()
    with modal.enable_output():
        print(f"Modal app ID: {deployment_id()}", flush=True)
        print(f"Model weights: {prepare.remote()}", flush=True)
        url = serve.get_web_url()
        if not url:
            raise RuntimeError("Modal web endpoint unavailable.")
        with spring_server(jar, url) as (server, _):
            print(f"Open {LOCAL_URL}  (Ctrl+C to stop)", flush=True)
            if args.check:
                subprocess.run(["node", "smoke.mjs"], cwd=ROOT / "frontend", check=True)
            elif server.wait() != 0:
                raise RuntimeError("Spring Boot exited unexpectedly.")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("Stopped.")
