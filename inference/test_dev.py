"""Local lifecycle tests. No Modal calls or real credentials."""

from contextlib import redirect_stdout
from io import StringIO
from threading import Event
from unittest import TestCase, main
from unittest.mock import Mock, patch
from urllib.request import Request

import dev


class LifecycleTests(TestCase):
    def test_ready_then_parent_close_waits_for_empty_container_list(self):
        healthy = Event()

        def parent_pipe(*_):
            healthy.wait(3)
            return b""

        class Output(StringIO):
            def write(self, text):
                if text == "BTS_READY":
                    healthy.set()
                return super().write(text)

        output = Output()
        with (
            patch.object(dev, "app") as app,
            patch.object(dev, "prepare") as prepare,
            patch.object(dev, "serve") as serve,
            patch.object(dev, "spring_server") as spring,
            patch.object(dev, "executable_jar"),
            patch.object(dev, "build_opener") as opener,
            patch.object(dev.os, "read", side_effect=parent_pipe),
            patch.object(dev.subprocess, "check_output", side_effect=[b'[{}]', b'[]']) as listing,
            patch.object(dev, "sleep"),
            redirect_stdout(output),
        ):
            app.app_id = "ap-local"
            serve.get_web_url.return_value = "https://example.invalid"
            spring.return_value.__enter__.return_value = (
                Mock(), Mock(token_id="test", token_secret="test-secret"),
            )
            opener.return_value.open.return_value.__enter__.return_value.status = 200
            dev.main()
            prepare.spawn.assert_called_once()
            spring.return_value.__exit__.assert_called_once()
            app.run.return_value.__exit__.assert_called_once()
            self.assertEqual(listing.call_count, 2)
            self.assertIn("ap-local", listing.call_args.args[0])
            self.assertIn("BTS_READY\nBTS_STOPPING\nBTS_STOPPED", output.getvalue())
            self.assertNotIn("test-secret", output.getvalue())

    def test_cancel_preparation(self):
        stopped = Event()
        with patch.object(dev, "prepare") as prepare:
            def cancel(**_):
                stopped.set()
                raise TimeoutError()
            job = prepare.spawn.return_value
            job.get.side_effect = cancel
            dev.prepare_weights(stopped)
            job.cancel.assert_called_once_with(terminate_containers=True)

    def test_failed_inspection_never_reports_off(self):
        output = StringIO()
        with patch.object(dev.subprocess, "check_output", return_value=b"invalid"), redirect_stdout(output):
            with self.assertRaises(ValueError):
                dev.wait_for_shutdown("ap-local")
        self.assertNotIn("BTS_STOPPED", output.getvalue())

    def test_no_credentials_forwarded_to_another_host(self):
        req = Request("https://example.invalid/health")
        with self.assertRaises(RuntimeError):
            dev.HealthRedirect().redirect_request(req, None, 303, "", {}, "https://other.invalid/health?id=1")


if __name__ == "__main__":
    main()
