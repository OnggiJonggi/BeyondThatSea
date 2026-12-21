"""실제 Modal 호출과 인증 정보 없이 기동과 종료 흐름을 검증한다."""

from contextlib import nullcontext, redirect_stderr, redirect_stdout
from io import StringIO
from threading import Event
from unittest import TestCase, main
from unittest.mock import Mock, patch
from urllib.request import Request

import app
import dev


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


if __name__ == "__main__":
    main()
