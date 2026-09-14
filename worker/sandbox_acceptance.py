"""Run on the dedicated Linux runsc host before enabling its registered worker.
Uses only these authored fixtures, never community submissions. Outputs a JSON report.
"""
import json
import os
from pathlib import Path
import platform
import tempfile
import threading
from worker import Sandbox, command


def main():
    if platform.system() != "Linux" or "runsc" not in json.loads(command(["docker", "info", "--format", "{{json .Runtimes}} "])):
        raise SystemExit("NOT_RUN: a dedicated Linux Docker host with runsc is required")
    image = os.environ["OBH_RUNTIME_IMAGE"]
    profile = os.environ["OBH_RUNTIME_PROFILE"]
    if profile != "PYTHON_312_V1":
        raise SystemExit("This acceptance fixture requires the Python 3.12 profile")
    results = {}
    with tempfile.TemporaryDirectory(prefix="obh-acceptance-", dir=os.environ.get("OBH_WORK_ROOT")) as path:
        root = Path(path)
        root.chmod(0o755)
        source = root / "main.py"
        box = Sandbox(image, profile, root, threading.Event())
        config = {"timeoutSeconds": 8, "memoryMiB": 128, "cases": [{"input": "hello\n", "expected": "hello\n"}]}
        try:
            source.write_text("import sys\nprint(sys.stdin.readline().strip())\n")
            source.chmod(0o444)
            results["algorithm"] = box.algorithm(config)[0]["status"] == "PASSED"
            source.chmod(0o644)
            source.write_text("while True: pass\n")
            source.chmod(0o444)
            config["timeoutSeconds"] = 2
            results["time_limit"] = box.algorithm(config)[0]["status"] == "TIME_LIMIT"
            source.chmod(0o644)
            source.write_text("import os,socket\nassert 'OBH_WORKER_TOKEN' not in os.environ\nassert not os.path.exists('/var/run/docker.sock')\ntry:\n socket.create_connection(('1.1.1.1',443),1)\n raise AssertionError('egress allowed')\nexcept OSError: pass\ntry:\n open('/forbidden','w')\n raise AssertionError('root writable')\nexcept OSError: pass\nprint('isolated')\n")
            source.chmod(0o444)
            config.update(timeoutSeconds=8, cases=[{"input": "", "expected": "isolated\n"}])
            results["isolation"] = box.algorithm(config)[0]["status"] == "PASSED"
            source.chmod(0o644)
            source.write_text("from http.server import BaseHTTPRequestHandler,HTTPServer\nclass Handler(BaseHTTPRequestHandler):\n def do_GET(self):\n  self.send_response(200);self.end_headers();self.wfile.write(b'ok')\nHTTPServer(('127.0.0.1',8080),Handler).serve_forever()\n")
            source.chmod(0o444)
            config["cases"] = [{"input": "", "expected": "ok", "path": "/health", "method": "GET", "statusCode": 200}]
            results["http_black_box"] = box.backend(config)[0]["status"] == "PASSED"
        finally:
            box.close()
            source.chmod(0o644)
    print(json.dumps({"runtime": "runsc", "image": image, "results": results, "passed": all(results.values())}, indent=2))
    if not all(results.values()):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
