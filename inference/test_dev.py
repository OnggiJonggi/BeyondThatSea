"""실제 Modal 호출과 인증 정보 없이 기동과 종료 흐름을 검증한다."""

import subprocess
from contextlib import nullcontext, redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
from threading import Event
from unittest import TestCase, main
from unittest.mock import Mock, patch
from urllib.request import Request

import app
import dev
import run


class SnapshotTests(TestCase):
    def test_snapshot_waits_for_healthy_engine(self) -> None:
        process = Mock()
        process.poll.return_value = None
        response = Mock(status=200)
        with (
            patch.object(app, "urlopen") as request,
            patch.object(app.time, "sleep") as sleep,
        ):
            request.side_effect = [ConnectionRefusedError(), nullcontext(response)]

            app.wait_for_engine(process)

            sleep.assert_called_once_with(1)
            self.assertEqual(request.call_count, 2)

    def test_failed_engine_prevents_snapshot(self) -> None:
        process = Mock(returncode=1)
        process.poll.return_value = 1

        with self.assertRaisesRegex(RuntimeError, "exited with code 1"):
            app.wait_for_engine(process)


class LifecycleTests(TestCase):
    def test_monitor_signals_failure_without_exposing_error_details(self) -> None:
        stopped = Event()
        failed = Event()
        errors = StringIO()
        token = Mock(token_id="test", token_secret="test-secret")
        with patch.object(dev, "build_opener") as opener, redirect_stderr(errors):
            opener.return_value.open.side_effect = RuntimeError("test-secret")

            dev.monitor("https://example.invalid", token, stopped, failed)

        self.assertTrue(stopped.is_set())
        self.assertTrue(failed.is_set())
        self.assertIn("RuntimeError", errors.getvalue())
        self.assertNotIn("test-secret", errors.getvalue())

    def test_ready_then_parent_close_waits_for_empty_container_list(self) -> None:
        ready_reported = Event()

        def parent_pipe(*_) -> bytes:
            ready_reported.wait(3)
            return b""

        class Output(StringIO):
            def write(self, text: str) -> int:
                if text == "BTS_READY":
                    ready_reported.set()
                return super().write(text)

        output = Output()
        with (
            patch.object(dev, "deployment_id", return_value="ap-local"),
            patch.object(dev, "prepare") as prepare,
            patch.object(dev, "serve") as serve,
            patch.object(dev, "spring_server") as spring,
            patch.object(dev, "executable_jar"),
            patch.object(dev, "build_opener") as opener,
            patch.object(dev.os, "read", side_effect=parent_pipe),
            patch.object(
                dev.subprocess, "check_output", side_effect=[b"[{}]", b"[]"]
            ) as listing,
            patch.object(dev, "sleep"),
            redirect_stdout(output),
        ):
            serve.get_web_url.return_value = "https://example.invalid"
            spring.return_value.__enter__.return_value = (
                Mock(),
                Mock(token_id="test", token_secret="test-secret"),
            )
            open_request = opener.return_value.open
            open_request.return_value.__enter__.return_value.status = 200

            dev.main()

            prepare.spawn.assert_called_once()
            request = open_request.call_args.args[0]
            self.assertEqual(request.full_url, "https://example.invalid/health")
            self.assertEqual(request.get_header("Modal-key"), "test")
            self.assertEqual(request.get_header("Modal-secret"), "test-secret")
            spring.return_value.__exit__.assert_called_once()
            self.assertEqual(listing.call_count, 2)
            self.assertIn("ap-local", listing.call_args.args[0])
            self.assertIn("BTS_READY\nBTS_STOPPING\nBTS_STOPPED", output.getvalue())
            self.assertNotIn("test-secret", output.getvalue())

    def test_cancel_preparation(self) -> None:
        stopped = Event()

        def cancel(**_) -> None:
            stopped.set()
            raise TimeoutError()

        with patch.object(dev, "prepare") as prepare:
            job = prepare.spawn.return_value
            job.get.side_effect = cancel

            dev.prepare_weights(stopped)

            job.cancel.assert_called_once_with(terminate_containers=True)

    def test_failed_inspection_never_reports_off(self) -> None:
        output = StringIO()
        with (
            patch.object(dev.subprocess, "check_output", return_value=b"invalid"),
            redirect_stdout(output),
            self.assertRaises(ValueError),
        ):
            dev.wait_for_shutdown("ap-local")

        self.assertNotIn("BTS_STOPPED", output.getvalue())

    def test_no_credentials_forwarded_to_another_host(self) -> None:
        request = Request("https://example.invalid/health")

        with self.assertRaises(RuntimeError):
            dev.HealthRedirect().redirect_request(
                request, None, 303, "", {}, "https://other.invalid/health?id=1"
            )


class SpringServerTests(TestCase):
    def _mock_tokens(self, events: list[str]) -> tuple[Mock, Mock]:
        token = Mock(token_id="tok-1", token_secret="secret-1")
        tokens = Mock()
        tokens.create.return_value = token
        tokens.list.return_value = []
        tokens.delete.side_effect = lambda token_id: events.append(
            f"delete:{token_id}"
        )
        return tokens, token

    def _mock_process(
        self, events: list[str], *, timeout_on_terminate: bool = False
    ) -> Mock:
        process = Mock()
        process.poll.return_value = None
        process.terminate.side_effect = lambda: events.append("terminate")

        def wait(timeout: int | None = None) -> int:
            if timeout_on_terminate and timeout is not None:
                events.append("wait_timeout")
                raise subprocess.TimeoutExpired(cmd="java", timeout=timeout)
            events.append("wait")
            return 0

        process.wait.side_effect = wait
        process.kill.side_effect = lambda: events.append("kill")
        return process

    def test_normal_exit_stops_spring_before_deleting_proxy_token(self) -> None:
        events: list[str] = []
        tokens, token = self._mock_tokens(events)
        process = self._mock_process(events)
        output = StringIO()
        with (
            patch.object(
                run.modal.Workspace,
                "from_context",
                return_value=Mock(proxy_tokens=tokens),
            ),
            patch.object(run, "check_proxy"),
            patch.object(run.subprocess, "Popen", return_value=process),
            patch.object(run, "wait_for_spring"),
            redirect_stdout(output),
        ):
            with run.spring_server(Path("app.jar"), "https://example.invalid") as pair:
                self.assertEqual(pair, (process, token))
                events.append("yielded")

        self.assertEqual(events, ["yielded", "terminate", "wait", "delete:tok-1"])
        self.assertNotIn("secret-1", output.getvalue())

    def test_exception_exit_stops_spring_before_deleting_proxy_token(self) -> None:
        events: list[str] = []
        tokens, _ = self._mock_tokens(events)
        process = self._mock_process(events)
        with (
            patch.object(
                run.modal.Workspace,
                "from_context",
                return_value=Mock(proxy_tokens=tokens),
            ),
            patch.object(run, "check_proxy"),
            patch.object(run.subprocess, "Popen", return_value=process),
            patch.object(run, "wait_for_spring"),
            redirect_stdout(StringIO()),
        ):
            with self.assertRaisesRegex(RuntimeError, "boom"):
                with run.spring_server(Path("app.jar"), "https://example.invalid"):
                    events.append("raising")
                    raise RuntimeError("boom")

        self.assertEqual(events, ["raising", "terminate", "wait", "delete:tok-1"])

    def test_terminate_timeout_kills_spring_before_deleting_proxy_token(self) -> None:
        events: list[str] = []
        tokens, _ = self._mock_tokens(events)
        process = self._mock_process(events, timeout_on_terminate=True)
        with (
            patch.object(
                run.modal.Workspace,
                "from_context",
                return_value=Mock(proxy_tokens=tokens),
            ),
            patch.object(run, "check_proxy"),
            patch.object(run.subprocess, "Popen", return_value=process),
            patch.object(run, "wait_for_spring"),
            redirect_stdout(StringIO()),
        ):
            with run.spring_server(Path("app.jar"), "https://example.invalid"):
                pass

        self.assertEqual(
            events, ["terminate", "wait_timeout", "kill", "wait", "delete:tok-1"]
        )

    def test_startup_failure_still_deletes_proxy_token(self) -> None:
        events: list[str] = []
        tokens, _ = self._mock_tokens(events)
        with (
            patch.object(
                run.modal.Workspace,
                "from_context",
                return_value=Mock(proxy_tokens=tokens),
            ),
            patch.object(run, "check_proxy", side_effect=RuntimeError("proxy failed")),
            redirect_stdout(StringIO()),
        ):
            with self.assertRaisesRegex(RuntimeError, "proxy failed"):
                with run.spring_server(Path("app.jar"), "https://example.invalid"):
                    pass

        self.assertEqual(events, ["delete:tok-1"])


if __name__ == "__main__":
    main()
