"""Vite 개발 서버 전용 자식 프로세스. 별도 HTTP 제어 포트를 열지 않는다."""

import json
import os
import subprocess
import sys
from threading import Event, Thread
from time import monotonic, sleep
from typing import Any
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

from run import (
    ENVIRONMENT,
    ProxyToken,
    deployment_id,
    executable_jar,
    prepare,
    proxy_request,
    serve,
    spring_server,
)


class HealthRedirect(HTTPRedirectHandler):
    """인증 헤더 보호를 위해 동일 경로의 Modal 결과 조회만 허용한다."""

    def redirect_request(
        self,
        req: Request,
        fp: Any,
        code: int,
        msg: str,
        headers: Any,
        newurl: str,
    ) -> Request | None:
        original = urlsplit(req.full_url)
        target = urlsplit(newurl)
        if code != 303 or target[:3] != original[:3] or not target.query:
            raise RuntimeError("Unexpected health redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def monitor(url: str, token: ProxyToken, stopped: Event, failed: Event) -> None:
    request = proxy_request(url.rstrip("/") + "/health", token)
    try:
        opener = build_opener(HealthRedirect())
        ready_reported = False
        while not stopped.is_set():
            with opener.open(request, timeout=180) as response:
                if response.status != 200:
                    raise RuntimeError("vLLM is unavailable")
            if not ready_reported and not stopped.is_set():
                print("BTS_READY", flush=True)
                ready_reported = True
            # 개발 스위치가 켜져 있는 동안만 주기적으로 요청해 L4 한 대를 유지한다.
            stopped.wait(30)
    # 감시 스레드의 예외는 부모에게 전파되지 않아 어떤 실패든 종료 신호로 전달한다.
    except Exception as error:  # noqa: BLE001
        if not stopped.is_set():
            print(f"vLLM health check failed ({type(error).__name__})", file=sys.stderr)
            failed.set()
            stopped.set()


def wait_for_shutdown(app_id: str) -> None:
    deadline = monotonic() + 660
    while monotonic() < deadline:
        raw = subprocess.check_output(
            [
                sys.executable,
                "-m",
                "modal",
                "container",
                "list",
                "--app-id",
                app_id,
                "--env",
                ENVIRONMENT,
                "--json",
            ],
            timeout=25,
        )
        if json.loads(raw) == []:
            print("BTS_STOPPED", flush=True)
            return
        sleep(2)
    raise RuntimeError(f"Check Modal containers manually for {app_id}")


def prepare_weights(stopped: Event) -> None:
    job = prepare.spawn()
    while not stopped.is_set():
        try:
            job.get(timeout=2)
            return
        except TimeoutError:
            continue
    job.cancel(terminate_containers=True)


def main() -> None:
    stopped = Event()
    failed = Event()

    def watch_parent() -> None:
        # 종료 버튼을 누르거나 부모 프로세스가 사라지면 입력 파이프가 닫힌다.
        try:
            os.read(0, 1)
        finally:
            stopped.set()

    Thread(target=watch_parent, daemon=True).start()
    try:
        jar = executable_jar()
        app_id = deployment_id()
    except SystemExit:
        print("BTS_NOT_STARTED", flush=True)
        raise
    try:
        print(f"Modal app ID: {app_id}", flush=True)
        if stopped.is_set():
            return
        print("BTS_STAGE weights", flush=True)
        prepare_weights(stopped)
        if stopped.is_set():
            return
        url = serve.get_web_url()
        if not url:
            raise RuntimeError("Missing web endpoint")
        print("BTS_STAGE spring", flush=True)
        with spring_server(jar, url) as (server, token):
            print("BTS_STAGE engine", flush=True)
            Thread(
                target=monitor, args=(url, token, stopped, failed), daemon=True
            ).start()
            try:
                while not stopped.wait(1):
                    if server.poll() is not None:
                        raise RuntimeError("Spring Boot exited")
                if failed.is_set():
                    raise RuntimeError("Model unavailable")
            finally:
                stopped.set()
                print("BTS_STOPPING", flush=True)
    finally:
        wait_for_shutdown(app_id)


if __name__ == "__main__":
    if sys.argv[1:] == ["--status"]:
        # vLLM에 요청하면 GPU가 기동되므로 통계 API만 조회한다.
        print(serve.get_current_stats().num_total_runners)
    elif len(sys.argv) == 1:
        main()
    else:
        raise SystemExit("Usage: dev.py [--status]")
