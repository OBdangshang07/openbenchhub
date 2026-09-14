"""Run only against scripts/smoke-stack.ps1's isolated fixture service on port 18082."""
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import uuid
import zipfile
from obh_cli import transport

ROOT = Path(__file__).resolve().parent.parent
API = "http://localhost:18082"
PREVIEW = "http://localhost:18083"
WORK = ROOT / ".runtime" / ("smoke-" + uuid.uuid4().hex[:10])
WORK.mkdir(parents=True)
config = dict(line.split("=", 1) for line in (ROOT / ".env").read_text(encoding="utf-8").splitlines() if line and not line.startswith("#"))
checks = []


def api(path, method="GET", body=None, token=None, headers=None):
    raw, _, _ = transport(API + path, method, body, token, headers)
    return json.loads(raw) if raw else None


def account():
    return api("/api/v1/auth/register", "POST", {"login": "smoke_" + uuid.uuid4().hex[:12], "password": uuid.uuid4().hex})["accessToken"]


def spec(category, mode, kind):
    return {"title": "Explicit smoke fixture — " + category, "summary": "Synthetic API/browser test fixture; no model was called.",
            "category": category, "kind": "HOSTED", "prompt": "Produce the fixture output.", "license": "CC0-1.0", "attribution": "OpenBenchHub automated smoke test",
            "tags": ["smoke-fixture"], "resourceIds": [], "output": {"kind": kind, "requiredFiles": ["index.html"] if kind == "STATIC_SITE" else []},
            "permissions": {"network": False, "browser": True, "shell": False, "networkAllowList": []},
            "limits": {"maxSeconds": 3600, "maxAttempts": 1, "maxTokens": 100000},
            "evaluation": {"mode": mode, "criteria": [], "instructions": "Evaluate the explicit fixture output; this is not a model benchmark result."}}


def publish(author, admin, definition, numeric=False):
    version = api("/api/v1/benchmarks", "POST", {"slug": "smoke-" + uuid.uuid4().hex[:12], "number": "1.0.0", "spec": definition}, author)
    if numeric:
        api("/api/v1/versions/" + version["id"] + "/numeric-key", "PUT", {"expected": "42", "absoluteTolerance": "0", "relativeTolerance": "0"}, author)
    api("/api/v1/versions/" + version["id"] + "/request-review", "POST", token=author)
    return api("/api/v1/admin/versions/" + version["id"] + "/review", "POST", {"approve": True, "note": "Fixture-only automated verification"}, admin)


def cli(*args, token=None):
    environment = dict(os.environ)
    if token:
        environment["OBH_TOKEN"] = token
    process = subprocess.run([sys.executable, "-m", "obh_cli", *map(str, args)], env=environment, capture_output=True, text=True, encoding="utf-8")
    if process.returncode:
        raise AssertionError(process.stderr)
    return process.stdout


def fill_result(path, artifact=None):
    result = json.loads(path.read_text(encoding="utf-8"))
    result["run"] = {"model": "TEST_FIXTURE_NOT_A_MODEL", "provider": "test-fixture", "harness": "smoke-test", "harnessVersion": "1.0", "attempts": 1,
                     "humanEdited": False, "networkUsed": False, "durationSeconds": 1, "totalTokens": 0, "notes": "Synthetic verification input. No model call was made."}
    if artifact:
        result["artifactPath"] = artifact
    else:
        result["textContent"] = "42"
    path.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")


for _ in range(60):
    try:
        if api("/actuator/health")["status"] == "UP":
            break
    except Exception:
        time.sleep(1)
else:
    raise RuntimeError("Isolated smoke API is not ready")

admin = api("/api/v1/auth/login", "POST", {"login": config["BOOTSTRAP_ADMIN_LOGIN"], "password": config["BOOTSTRAP_ADMIN_PASSWORD"]})["accessToken"]
author = account()
participant = account()
definition = spec("MATH", "NUMERIC_EXACT", "TEXT")
boundary = "resource-" + uuid.uuid4().hex
resource = b"Fixture resource: multiply six by seven."
upload = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"purpose\"\r\n\r\nRESOURCE\r\n"
          f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"material.txt\"\r\nContent-Type: text/plain\r\n\r\n").encode() + resource + f"\r\n--{boundary}--\r\n".encode()
raw, _, _ = transport(API + "/api/v1/assets", "POST", upload, author, {"Content-Type": "multipart/form-data; boundary=" + boundary})
definition["resourceIds"] = [json.loads(raw)["id"]]
numeric = publish(author, admin, definition, numeric=True)
numeric_dir = WORK / "numeric"
cli("fetch", numeric["fixedUrl"], numeric_dir)
assert (numeric_dir / "resources" / "material.txt").read_bytes() == resource
fill_result(numeric_dir / "result.json")
draft = json.loads(cli("submit", numeric_dir / "result.json", "--api", API, token=participant))
assert draft["status"] == "DRAFT"
sealed = json.loads(cli("submit", numeric_dir / "result.json", "--api", API, "--seal", token=participant))
retry = json.loads(cli("submit", numeric_dir / "result.json", "--api", API, "--seal", token=participant))
assert draft["submissionId"] == sealed["submissionId"] == retry["submissionId"]
evaluations = api("/api/v1/submissions/" + sealed["submissionId"] + "/evaluations")
assert len(evaluations) == 1 and evaluations[0]["score"] == 100
assert sealed["provenance"] == "SELF_REPORTED" and sealed["leaderboardEligibility"] == "COMMUNITY_ONLY"
checks.extend(["CLI fetch verifies canonical manifest and resource digest", "CLI draft/create/seal/retry reuses one submission", "Real numeric evaluation with no model provenance claim"])
print("CLI numeric workflow passed", flush=True)

frontend = publish(author, admin, spec("FRONTEND", "HUMAN_PAIRWISE", "STATIC_SITE"))
site_dir = WORK / "site"
cli("fetch", frontend["fixedUrl"], site_dir)
html = """<!doctype html><html><head><meta charset='utf-8'><link rel='stylesheet' href='style.css'></head><body>
<h1>Fixture preview</h1><script>
window.fixture = {script: true};
try { window.parent.document.body.dataset.hacked = 'yes'; window.fixture.parentAccess = 'allowed'; } catch(e) { window.fixture.parentAccess = 'blocked'; }
try { localStorage.setItem('test','secret'); window.fixture.storage = 'allowed'; } catch(e) { window.fixture.storage = 'blocked'; }
fetch('http://localhost:18082/api/v1/catalog').then(()=>window.fixture.network='allowed').catch(()=>window.fixture.network='blocked');
</script><script type='module' src='app.js'></script></body></html>"""
with zipfile.ZipFile(site_dir / "site.zip", "w", zipfile.ZIP_DEFLATED) as archive:
    archive.writestr("index.html", html)
    archive.writestr("style.css", "h1 {color: rgb(15, 100, 170)}")
    archive.writestr("app.js", "window.fixture.module = 'loaded';")
fill_result(site_dir / "result.json", "site.zip")
site_submission = json.loads(cli("submit", site_dir / "result.json", "--api", API, "--seal", token=participant))
site = api("/api/v1/submissions/" + site_submission["submissionId"])
raw, headers, _ = transport(site["previewUrl"])
assert b"Fixture preview" in raw
assert "sandbox allow-scripts" in ";".join(headers.get_all("Content-Security-Policy"))
assert not headers.get("X-Frame-Options")
checks.append("Independent Nginx preview serves sealed assets with CSP and without X-Frame-Options denial")

from playwright.sync_api import sync_playwright
with sync_playwright() as playwright:
    executable = os.environ.get("OBH_CHROMIUM")
    browser = playwright.chromium.launch(headless=True, executable_path=executable)
    page = browser.new_page()
    parent = "<html><body><iframe title='fixture' sandbox='allow-scripts' referrerpolicy='no-referrer' src='" + site["previewUrl"] + "'></iframe></body></html>"
    # A real loopback navigation establishes the browser's network address space.
    # Fulfilling a synthetic top-level route can incorrectly trigger local-network restrictions.
    page.goto(API + "/docs", wait_until="domcontentloaded")
    page.set_content(parent)
    page.frame_locator("iframe").locator("h1").wait_for()
    frame = next(frame for frame in page.frames if frame.url.startswith(PREVIEW))
    frame.wait_for_function("window.fixture && window.fixture.module === 'loaded' && window.fixture.network === 'blocked'")
    actual = frame.evaluate("window.fixture")
    assert actual == {"script": True, "parentAccess": "blocked", "storage": "blocked", "network": "blocked", "module": "loaded"}, actual
    assert page.evaluate("document.body.dataset.hacked || null") is None
    assert frame.locator("h1").evaluate("element => getComputedStyle(element).color") == "rgb(15, 100, 170)"
    browser.close()
checks.extend(["Chromium renders local CSS and module JavaScript", "Sandbox denies parent DOM and localStorage access", "CSP blocks a scripted API fetch"])
api("/api/v1/admin/submissions/" + site["id"] + "/hide", "POST", {"note": "End of fixture preview test"}, admin)
try:
    transport(site["previewUrl"])
    raise AssertionError("Hidden artifact remained publicly available")
except ValueError as ex:
    assert "HTTP 404" in str(ex)
checks.append("Moderation immediately revokes preview access")
report = {"passed": True, "checks": checks, "api": API, "testDatabaseOnly": True, "modelCallsMade": 0, "browserAssertions": actual}
(ROOT / "docs" / "smoke-verification.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
print(json.dumps(report, ensure_ascii=False, indent=2))
