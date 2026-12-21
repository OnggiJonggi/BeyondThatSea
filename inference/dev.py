"""Private child process of the local Vite development server. No HTTP control port."""

import json
import os
import subprocess
import sys
from threading import Event, Thread
from time import monotonic, sleep
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

from app import app, prepare, serve
from run import ENVIRONMENT, executable_jar, spring_server


class HealthRedirect(HTTPRedirectHandler):
    # Modal can redirect a cold request to the same path with a result query.
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        old, new = urlsplit(req.full_url), urlsplit(newurl)
        if code != 303 or new[:3] != old[:3] or not new.query:
            raise RuntimeError("Unexpected health redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def monitor(url, token, stopped, failed):
    request = Request(url.rstrip("/") + "/health", headers={
        "Modal-Key": token.token_id, "Modal-Secret": token.token_secret,
    })
    try:
        opener = build_opener(HealthRedirect())
        first = True
        while not stopped.is_set():
            with opener.open(request, timeout=180) as response:
                if response.status != 200:
                    raise RuntimeError("vLLM is unavailable")
            if first and not stopped.is_set():
                print("BTS_READY", flush=True)
                first = False
            # Keep one L4 warm only while the development switch is on.
            stopped.wait(30)
    except Exception as error:
        if not stopped.is_set():
            print(f"vLLM health check failed ({type(error).__name__})", file=sys.stderr)
            failed.set()
            stopped.set()


def wait_for_shutdown(app_id):
    deadline = monotonic() + 90
    while monotonic() < deadline:
        raw = subprocess.check_output([
            sys.executable, "-m", "modal", "container", "list", "--app-id", app_id,
            "--env", ENVIRONMENT, "--json",
        ], timeout=25)
        if json.loads(raw) == []:
            print("BTS_STOPPED", flush=True)
            return
        sleep(2)
    raise RuntimeError(f"Check Modal containers manually for {app_id}")


def prepare_weights(stopped):
    job = prepare.spawn()
    while not stopped.is_set():
        try:
            job.get(timeout=2)
            return
        except TimeoutError:
            continue
    job.cancel(terminate_containers=True)


def main():
    stopped, failed = Event(), Event()

    def watch_parent():
        # Both the stop button and loss of the parent close this pipe.
        try:
            os.read(0, 1)
        finally:
            stopped.set()

    Thread(target=watch_parent, daemon=True).start()
    try:
        jar = executable_jar()
    except SystemExit:
        print("BTS_NOT_STARTED", flush=True)
        raise
    app_id = None
    try:
        with app.run(environment_name=ENVIRONMENT):
            app_id = app.app_id
            print(f"Modal app ID: {app_id}", flush=True)
            if stopped.is_set():
                return
            prepare_weights(stopped)
            if stopped.is_set():
                return
            url = serve.get_web_url()
            if not url:
                raise RuntimeError("Missing web endpoint")
            with spring_server(jar, url) as (server, token):
                Thread(target=monitor, args=(url, token, stopped, failed), daemon=True).start()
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
        if app_id:
            wait_for_shutdown(app_id)


if __name__ == "__main__":
    main()
