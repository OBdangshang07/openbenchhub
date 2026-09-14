"""OpenBenchHub dedicated Linux worker. Requires Docker with the runsc runtime.

Never run this service on the API/database host. It deliberately has no runc fallback.
Hidden expected outputs stay in this trusted process, outside candidate containers.
"""
from __future__ import annotations
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import platform
import re
import subprocess
import tempfile
import threading
import time
import urllib.error
import urllib.request
import uuid
import zipfile

MAX_OUTPUT = 1024 * 1024
MAX_UPLOAD = 20 * 1024 * 1024
IMAGE = re.compile(r"[a-z0-9./:_-]+@sha256:[0-9a-f]{64}\Z")
PATH = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_./-]{0,179}\Z")


def unpack(data: bytes, directory: Path) -> None:
    """No extractall, links, absolute paths, case collisions, or unbounded expansion."""
    names, total = set(), 0
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        if len(entries) > 256:
            raise ValueError("archive entry limit")
        for entry in entries:
            name = entry.orig_filename.rstrip("/") if entry.is_dir() else entry.orig_filename
            if not PATH.fullmatch(name) or any(p in ("", ".", "..") for p in name.split("/")):
                raise ValueError("unsafe archive path")
            if name.lower() in names or (entry.external_attr >> 16) & 0o170000 == 0o120000:
                raise ValueError("duplicate path or symlink")
            names.add(name.lower())
            target = directory / name
            if entry.is_dir():
                target.mkdir(parents=True, exist_ok=True)
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            with archive.open(entry) as source, target.open("xb") as out:
                while chunk := source.read(65536):
                    total += len(chunk)
                    if total > 50 * 1024 * 1024:
                        raise ValueError("archive expansion limit")
                    out.write(chunk)
            target.chmod(0o444)
        for path in directory.rglob("*"):
            if path.is_dir():
                path.chmod(0o755)


def equal_http_body(actual: bytes, expected: str) -> bool:
    import decimal
    def same(a, b):
        if isinstance(a, bool) or isinstance(b, bool):
            return type(a) is type(b) and a == b
        if isinstance(a, dict) and isinstance(b, dict):
            return a.keys() == b.keys() and all(same(a[k], b[k]) for k in a)
        if isinstance(a, list) and isinstance(b, list):
            return len(a) == len(b) and all(same(x, y) for x, y in zip(a, b))
        return a == b
    try:
        return same(json.loads(actual, parse_float=decimal.Decimal), json.loads(expected, parse_float=decimal.Decimal))
    except (ValueError, UnicodeDecodeError, RecursionError):
        return actual.replace(b"\r\n", b"\n") == expected.encode().replace(b"\r\n", b"\n")


def command(args: list[str], timeout: float = 20) -> str:
    return subprocess.check_output(args, timeout=timeout, stderr=subprocess.DEVNULL).decode().strip()


def bounded(args: list[str], payload: bytes, timeout: float, stop: threading.Event) -> tuple[str, bytes, int]:
    started = time.monotonic()
    process = subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    result = bytearray()
    overflow = threading.Event()

    def read():
        while block := process.stdout.read(8192):
            if len(result) + len(block) > MAX_OUTPUT:
                overflow.set()
                process.kill()
                return
            result.extend(block)

    def write():
        try:
            process.stdin.write(payload)
            process.stdin.close()
        except (BrokenPipeError, OSError):
            pass

    reader = threading.Thread(target=read, daemon=True)
    writer = threading.Thread(target=write, daemon=True)
    reader.start()
    writer.start()
    status = None
    while process.poll() is None:
        if stop.is_set() or time.monotonic() - started > timeout:
            status = "TIME_LIMIT"
            process.kill()
            break
        time.sleep(0.02)
    process.wait(timeout=5)
    reader.join(timeout=5)
    writer.join(timeout=5)
    process.stdout.close()
    try:
        process.stdin.close()
    except (BrokenPipeError, OSError):
        pass
    if overflow.is_set():
        status = "OUTPUT_LIMIT"
    return status or ("COMPLETED" if process.returncode == 0 else "RUNTIME_ERROR"), bytes(result), int((time.monotonic() - started) * 1000)


class Sandbox:
    def __init__(self, image: str, runtime: str, root: Path, stop: threading.Event):
        if not IMAGE.fullmatch(image):
            raise ValueError("runtime image must be pinned by sha256")
        self.image, self.runtime, self.root, self.stop = image, runtime, root, stop
        self.names = set()

    def base(self, memory: int) -> tuple[str, list[str]]:
        name = "obh-job-" + uuid.uuid4().hex
        self.names.add(name)
        args = ["docker", "run", "--name", name, "--runtime=runsc", "--network=none", "--read-only",
                "--cap-drop=ALL", "--security-opt=no-new-privileges", "--pids-limit=64", "--cpus=1",
                f"--memory={memory}m", f"--memory-swap={memory}m", "--user=65534:65534", "--init",
                "--ulimit=nofile=128:128", "--ulimit=fsize=10485760:10485760", "--log-driver=none",
                "--tmpfs=/tmp:rw,noexec,nosuid,size=32m,mode=1777",
                "--mount", f"type=bind,source={self.root},target=/submission,readonly",
                "--workdir=/submission", "--env=PYTHONDONTWRITEBYTECODE=1"]
        return name, args

    def entry(self) -> list[str]:
        return ["python", "-B", "/submission/main.py"] if self.runtime == "PYTHON_312_V1" else ["node", "/submission/main.mjs"]

    def remove(self, name: str) -> None:
        subprocess.run(["docker", "rm", "-f", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=15)
        self.names.discard(name)

    def close(self):
        for name in list(self.names):
            self.remove(name)

    def algorithm(self, config: dict) -> list[dict]:
        results = []
        for case in config["cases"]:
            if self.stop.is_set():
                raise RuntimeError("lease stopped")
            name, args = self.base(config["memoryMiB"])
            try:
                status, output, elapsed = bounded(args + ["-i", self.image] + self.entry(), case["input"].encode(), config["timeoutSeconds"], self.stop)
                if status == "COMPLETED":
                    # Only CRLF/LF normalization; whitespace and final newline are otherwise significant.
                    status = "PASSED" if output.replace(b"\r\n", b"\n") == case["expected"].encode().replace(b"\r\n", b"\n") else "WRONG_ANSWER"
                elif status == "RUNTIME_ERROR":
                    if command(["docker", "inspect", "--format", "{{.State.OOMKilled}}", name]) == "true":
                        status = "MEMORY_LIMIT"
                results.append({"status": status, "wallMilliseconds": elapsed})
            finally:
                self.remove(name)
        return results

    def probe(self, name: str, case: dict, timeout: int) -> tuple[str, bytes, int]:
        # Probe runs in the same network namespace, but receives no expected answer or future test.
        # There is no bridge, host port, Internet access, callback credential or Docker socket in it.
        request = json.dumps({"method": case["method"], "path": case["path"], "body": case["input"], "headers": case.get("headers") or {"Content-Type": "application/json"}}).encode()
        py = "import sys,json,http.client,base64; r=json.load(sys.stdin); c=http.client.HTTPConnection('127.0.0.1',8080,timeout=30); c.request(r['method'],r['path'],body=r['body'].encode(),headers=r['headers']); s=c.getresponse(); b=s.read(1048577); print(json.dumps({'status':s.status,'body':base64.b64encode(b).decode()}))"
        js = "let b='';process.stdin.on('data',d=>b+=d);process.stdin.on('end',async()=>{let r=JSON.parse(b);let h=await import('node:http');let q=h.request({host:'127.0.0.1',port:8080,method:r.method,path:r.path,headers:r.headers},s=>{let a=[],n=0;s.on('data',d=>{n+=d.length;if(n>1048576){process.exit(2)}a.push(d)});s.on('end',()=>process.stdout.write(JSON.stringify({status:s.statusCode,body:Buffer.concat(a).toString('base64')})))});q.on('error',()=>process.exit(1));q.setTimeout(30000,()=>process.exit(1));q.end(r.body)})"
        tool = ["python", "-I", "-c", py] if self.runtime == "PYTHON_312_V1" else ["node", "-e", js]
        return bounded(["docker", "exec", "-i", "--workdir=/tmp", name] + tool, request, timeout, self.stop)

    def backend(self, config: dict) -> list[dict]:
        name, args = self.base(config["memoryMiB"])
        try:
            command(args + ["-d", self.image] + self.entry())
            # A fixed grace interval is part of the harness, not a hidden health request.
            if self.stop.wait(2):
                raise RuntimeError("lease stopped")
            results = []
            for case in config["cases"]:
                status, output, elapsed = self.probe(name, case, config["timeoutSeconds"])
                if status == "COMPLETED":
                    try:
                        response = json.loads(output)
                        actual = base64.b64decode(response["body"], validate=True)
                        status = "OUTPUT_LIMIT" if len(actual) > MAX_OUTPUT else "PASSED" if response["status"] == case["statusCode"] and equal_http_body(actual, case["expected"]) else "WRONG_ANSWER"
                    except (ValueError, KeyError):
                        status = "RUNTIME_ERROR"
                if status == "RUNTIME_ERROR":
                    state = json.loads(command(["docker", "inspect", "--format", "{{json .State}}", name]))
                    status = "MEMORY_LIMIT" if state["OOMKilled"] else "STARTUP_ERROR" if not state["Running"] else status
                results.append({"status": status, "wallMilliseconds": elapsed})
            return results
        finally:
            self.remove(name)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise RuntimeError("API redirects are not permitted")


class Worker:
    def __init__(self):
        self.base = os.environ["OBH_API_URL"].rstrip("/")
        if not self.base.startswith("https://") and not self.base.startswith(("http://localhost:", "http://127.0.0.1:")):
            raise ValueError("worker API needs HTTPS or loopback")
        self.key = os.environ["OBH_WORKER_TOKEN"]
        self.profile = os.environ["OBH_RUNTIME_PROFILE"]
        self.image = os.environ["OBH_RUNTIME_IMAGE"]
        if self.profile not in ("PYTHON_312_V1", "NODE_22_V1") or not IMAGE.fullmatch(self.image):
            raise ValueError("invalid runtime profile or unpinned image")
        self.opener = urllib.request.build_opener(NoRedirect())

    def api(self, path, body=None, lease=None, binary=False):
        headers = {"X-Worker-Key": self.key}
        if lease:
            headers["X-Lease-Token"] = lease
        if body is not None:
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(self.base + path, data=json.dumps(body).encode() if body is not None else None, headers=headers)
        with self.opener.open(request, timeout=20) as response:
            result = response.read(MAX_UPLOAD + 1 if binary else 2 * 1024 * 1024 + 1)
            if len(result) > (MAX_UPLOAD if binary else 2 * 1024 * 1024):
                raise ValueError("API response limit")
            return result if binary else json.loads(result)

    def run(self, job):
        stop = threading.Event()
        finished = threading.Event()
        route = "/internal/worker/jobs/" + job["jobId"]
        lease = job["leaseToken"]

        def heartbeat():
            while not finished.wait(15):
                try:
                    self.api(route + "/heartbeat", {}, lease)
                except Exception:
                    stop.set()
                    return

        pulse = threading.Thread(target=heartbeat, daemon=True)
        pulse.start()
        result = {"outcome": "INFRA_ERROR", "cases": [], "image": self.image, "isolation": "runsc"}
        try:
            config = job["config"]
            if config["runtime"] != self.profile or not job["assetFilename"].endswith(".zip"):
                raise ValueError("runtime or asset mismatch")
            data = self.api(route + "/asset", lease=lease, binary=True)
            if hashlib.sha256(data).hexdigest() != job["assetSha256"]:
                raise ValueError("asset integrity failure")
            with tempfile.TemporaryDirectory(prefix="obh-", dir=os.environ.get("OBH_WORK_ROOT")) as scratch:
                root = Path(scratch)
                root.chmod(0o755)
                unpack(data, root)
                sandbox = Sandbox(self.image, self.profile, root, stop)
                try:
                    cases = sandbox.algorithm(config) if config["kind"] == "HIDDEN_TESTS" else sandbox.backend(config)
                    result.update(outcome="COMPLETED", cases=cases)
                finally:
                    sandbox.close()
            if not stop.is_set():
                # Retry only the identical callback, never repeat execution after ambiguous completion.
                for attempt in range(3):
                    try:
                        self.api(route + "/complete", result, lease)
                        break
                    except urllib.error.HTTPError as error:
                        if error.code in (403, 404, 409):
                            break
                    except Exception:
                        if attempt == 2:
                            break
                        time.sleep(1)
        except Exception:
            if not stop.is_set():
                try:
                    self.api(route + "/complete", result, lease)
                except Exception:
                    pass
        finally:
            finished.set()
            pulse.join(timeout=25)

    def serve(self):
        if platform.system() != "Linux":
            raise RuntimeError("dedicated Linux host required")
        runtimes = json.loads(command(["docker", "info", "--format", "{{json .Runtimes}} "]))
        if "runsc" not in runtimes:
            raise RuntimeError("runsc is required; refusing to fall back to runc")
        command(["docker", "image", "inspect", self.image])
        probe = ["python", "--version"] if self.profile == "PYTHON_312_V1" else ["node", "--version"]
        version = command(["docker", "run", "--rm", "--runtime=runsc", "--network=none", "--read-only", "--cap-drop=ALL", "--security-opt=no-new-privileges", "--user=65534:65534", "--memory=128m", "--pids-limit=64", self.image] + probe)
        if not version.startswith("Python 3.12." if self.profile == "PYTHON_312_V1" else "v22."):
            raise RuntimeError("runtime image does not match the registered language profile")
        print("OpenBenchHub worker ready; runtime=" + self.profile, flush=True)
        while True:
            try:
                response = self.api("/internal/worker/claim", {})
                if response.get("job"):
                    self.run(response["job"])
                else:
                    time.sleep(response["retryAfterSeconds"])
            except Exception:
                # Do not print request headers, hidden tests, submitted output, or exception response bodies.
                print("Worker connection unavailable; retrying", flush=True)
                time.sleep(5)


if __name__ == "__main__":
    Worker().serve()
