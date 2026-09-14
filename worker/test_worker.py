import io
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch
import zipfile
import worker


class WorkerTest(unittest.TestCase):
    def archive(self, name, contents=b"fixture"):
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w") as z:
            z.writestr(name, contents)
        return buffer.getvalue().replace(name.replace("\\", "/").encode(), name.encode())

    def test_paths_and_case_collisions_are_rejected(self):
        for name in ["../escape", "/absolute", "a/../../escape", "a\\evil", "a//evil"]:
            with tempfile.TemporaryDirectory() as root, self.assertRaises(ValueError):
                worker.unpack(self.archive(name), Path(root))
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w") as z:
            z.writestr("main.py", "fixture")
            z.writestr("MAIN.py", "fixture")
        with tempfile.TemporaryDirectory() as root, self.assertRaises(ValueError):
            worker.unpack(buffer.getvalue(), Path(root))

    def test_archive_expansion_has_a_hard_limit(self):
        with tempfile.TemporaryDirectory() as root, self.assertRaises(ValueError):
            worker.unpack(self.archive("huge.txt", b"a" * (50 * 1024 * 1024 + 1)), Path(root))

    def test_stdout_is_bounded_and_times_out(self):
        status, data, _ = worker.bounded([sys.executable, "-c", "print('x'*2000000)"], b"", 10, threading.Event())
        self.assertEqual(status, "OUTPUT_LIMIT")
        self.assertLessEqual(len(data), worker.MAX_OUTPUT)
        status, _, _ = worker.bounded([sys.executable, "-c", "import time;time.sleep(10)"], b"", .15, threading.Event())
        self.assertEqual(status, "TIME_LIMIT")

    def test_cancel_interrupts_the_active_process(self):
        stop = threading.Event()
        stop.set()
        status, _, _ = worker.bounded([sys.executable, "-c", "import time;time.sleep(10)"], b"", 10, stop)
        self.assertEqual(status, "TIME_LIMIT")

    def test_sandbox_never_uses_runc_host_network_or_host_credentials(self):
        with tempfile.TemporaryDirectory() as root:
            box = worker.Sandbox("python@sha256:" + "a" * 64, "PYTHON_312_V1", Path(root), threading.Event())
            _, args = box.base(128)
            self.assertIn("--runtime=runsc", args)
            self.assertIn("--network=none", args)
            self.assertIn("--read-only", args)
            self.assertIn("--user=65534:65534", args)
            self.assertNotIn("--privileged", args)
            self.assertFalse(any("docker.sock" in x or "OBH_WORKER_TOKEN" in x for x in args))

    def test_http_json_comparison_ignores_formatting_but_not_boolean_types(self):
        self.assertTrue(worker.equal_http_body(b'{"x": 1.0, "y": 2}', '{"y":2,"x":1}'))
        self.assertFalse(worker.equal_http_body(b'{"x":true}', '{"x":1}'))
        self.assertFalse(worker.equal_http_body(b'{"x":"1"}', '{"x":1}'))

    def test_unpinned_image_is_rejected(self):
        with self.assertRaises(ValueError):
            worker.Sandbox("python:latest", "PYTHON_312_V1", Path("."), threading.Event())


if __name__ == "__main__":
    unittest.main()
