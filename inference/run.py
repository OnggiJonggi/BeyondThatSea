"""Run the local Spring app for the lifetime of a temporary Modal app."""

import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import socket
import subprocess
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4

import modal

from app import app, prepare, ready, serve

ROOT = Path(__file__).resolve().parents[1]
LOCAL_URL = "http://127.0.0.1:8080"
ENVIRONMENT = os.environ.get("MODAL_ENVIRONMENT", "main")


def check_proxy(token):
    request = Request(ready.get_web_url(), headers={
        "Modal-Key": token.token_id, "Modal-Secret": token.token_secret,
    })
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


@contextmanager
def spring_server(jar: Path, url: str):
    # Pass credentials to Java only. Never persist them or send them to the browser.
    tokens = modal.Workspace.from_context().proxy_tokens
    name = f"beyond-that-sea-{uuid4().hex[:8]}"
    print(f"Temporary proxy token name: {name}", flush=True)
    token = tokens.create(name=name)
    try:
        # RBAC workspaces create scoped tokens with no allowed environments.
        if any(t.token_id == token.token_id and t.scoped for t in tokens.list()):
            tokens.allow(token.token_id, ENVIRONMENT)
        check_proxy(token)
        env = dict(os.environ, MODAL_BASE_URL=url, MODAL_KEY=token.token_id,
                   MODAL_SECRET=token.token_secret)
        server = subprocess.Popen(["java", "-jar", str(jar), "--server.port=8080"],
                                  cwd=ROOT, env=env, stdin=subprocess.DEVNULL)
        try:
            for _ in range(90):
                if server.poll() is not None:
                    raise RuntimeError("Spring Boot failed to start.")
                try:
                    with urlopen(LOCAL_URL + "/actuator/health", timeout=1):
                        break
                except (URLError, TimeoutError):
                    time.sleep(0.5)
            else:
                raise TimeoutError("Spring Boot startup timed out.")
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


def executable_jar():
    jars = [p for p in (ROOT / "build/libs").glob("BeyondThatSea-*.jar")
            if not p.name.endswith("-plain.jar")]
    if len(jars) != 1:
        raise SystemExit("Build a single executable JAR first: gradlew clean bootJar")
    with socket.socket() as probe:
        if probe.connect_ex(("127.0.0.1", 8080)) == 0:
            raise SystemExit("Port 8080 is in use. Stop the local server first.")
    return jars[0]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true",
                        help="Send a real GPU-backed browser test question and exit.")
    args = parser.parse_args()
    jar = executable_jar()
    with modal.enable_output(), app.run(environment_name=ENVIRONMENT):
        print(f"Modal app ID: {app.app_id}", flush=True)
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
