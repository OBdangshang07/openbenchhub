"""Reference transport client. It neither runs agents nor grants task permissions."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import sys
from urllib import error, parse, request
import uuid

import rfc8785

MAX_FILE = 20 * 1024 * 1024


def origin(url: str) -> tuple[str, str, int]:
    parsed = parse.urlsplit(url)
    if parsed.scheme not in {"http", "https"} or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("Use an HTTP(S) URL without embedded credentials")
    if parsed.scheme == "http" and parsed.hostname not in {"localhost", "127.0.0.1", "::1"}:
        raise ValueError("Plain HTTP is supported only for local development")
    return parsed.scheme, parsed.hostname, parsed.port or (443 if parsed.scheme == "https" else 80)


class SameOriginRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if origin(req.full_url) != origin(newurl):
            raise ValueError("Cross-origin redirects are not allowed")
        if req.get_method() not in {"GET", "HEAD"}:
            raise ValueError("Submission endpoints must not redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def transport(url, method="GET", payload=None, token=None, headers=None, limit=1024 * 1024):
    origin(url)
    all_headers = {"Accept": "*/*", "User-Agent": "OpenBenchHub-CLI/0.1"}
    if headers:
        all_headers.update(headers)
    if token:
        all_headers["Authorization"] = "Bearer " + token
    data = payload
    if payload is not None and not isinstance(payload, bytes):
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        all_headers["Content-Type"] = "application/json"
    req = request.Request(url, data=data, headers=all_headers, method=method)
    try:
        with request.build_opener(SameOriginRedirect()).open(req, timeout=30) as response:
            raw = response.read(limit + 1)
            if len(raw) > limit:
                raise ValueError("Response exceeds the client's size limit")
            return raw, response.headers, response.url
    except error.HTTPError as ex:
        raw = ex.read(4096)
        try:
            body = json.loads(raw)
            message = f"{body.get('code', 'HTTP_ERROR')}: {body.get('message', '')}"
        except (ValueError, AttributeError):
            message = "Server rejected the request"
        raise ValueError(f"HTTP {ex.code}: {message}") from None


def write_json(path, value):
    path = Path(path)
    temporary = path.with_name(path.name + ".tmp-" + uuid.uuid4().hex)
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temporary.replace(path)


def safe_name(value):
    if not isinstance(value, str) or not re.fullmatch(r"[a-z0-9_][a-z0-9_.-]{0,159}", value):
        raise ValueError("Unsafe resource filename")
    return value


def fetch(args):
    url = args.url.rstrip("/")
    if not url.endswith("/benchmark.json"):
        _, _, final = transport(url)
        if not re.search(r"/b/[a-z0-9-]+/versions/\d+\.\d+\.\d+$", parse.urlsplit(final).path):
            raise ValueError("Expected a benchmark page that resolves to a fixed version")
        url = final + "/benchmark.json"
    raw, headers, _ = transport(url)
    manifest = json.loads(raw)
    if manifest.get("schema") != "openbenchhub/benchmark/v1":
        raise ValueError("Unsupported benchmark schema")
    if not manifest.get("runnable"):
        raise ValueError("This entry is an external index, not an adapted executable benchmark")
    canonical = rfc8785.dumps(manifest)
    if raw != canonical:
        raise ValueError("Server manifest is not RFC 8785 canonical JSON")
    digest = hashlib.sha256(canonical).hexdigest()
    if headers.get("ETag", "").strip('"') != digest:
        raise ValueError("Manifest ETag does not match its canonical SHA-256")
    destination = Path(args.directory).resolve()
    if destination.exists():
        raise ValueError("Destination already exists; choose a new workspace to avoid overwriting files")
    resources = manifest.get("resources", [])
    if len(resources) > 20:
        raise ValueError("Resource count exceeds 20")
    seen = set()
    for item in resources:
        name = safe_name(item["filename"])
        if name in seen or origin(item["url"]) != origin(url):
            raise ValueError("Duplicate resource or cross-origin resource URL")
        if not re.fullmatch(r"[0-9a-f]{64}", item["sha256"]) or not 0 < item["sizeBytes"] <= MAX_FILE:
            raise ValueError("Invalid resource size or digest")
        seen.add(name)
    destination.mkdir(parents=True)
    (destination / "benchmark.json").write_bytes(raw)
    (destination / "resources").mkdir()
    for item in resources:
        data, _, _ = transport(item["url"], limit=MAX_FILE)
        if len(data) != item["sizeBytes"] or hashlib.sha256(data).hexdigest() != item["sha256"]:
            raise ValueError("Resource digest mismatch: " + item["filename"])
        (destination / "resources" / item["filename"]).write_bytes(data)
    fixed = url.removesuffix("/benchmark.json")
    instruction, _, _ = transport(fixed + "/agent.md")
    (destination / "agent.md").write_bytes(instruction)
    template, _, _ = transport(fixed + "/result-template.json")
    result = json.loads(template)
    if result.get("versionId") != manifest["versionId"] or result.get("manifestHash") != digest:
        raise ValueError("Result template does not match the downloaded benchmark")
    write_json(destination / "result.json", result)
    write_json(destination / "fetch-receipt.json", {"manifestUrl": url, "manifestHash": digest, "versionId": manifest["versionId"], "resourcesVerified": len(resources)})
    print(f"Downloaded {manifest['id']}@{manifest['version']} to {destination}")
    print("Task files are inert. Configure your agent and sandbox, then fill in result.json with the actual run.")


def submit(args):
    api = args.api.rstrip("/")
    origin(api)
    if parse.urlsplit(api).path not in {"", "/"}:
        raise ValueError("--api must be the API origin without a path")
    token = os.environ.get("OBH_TOKEN")
    if not token:
        raise ValueError("Set OBH_TOKEN to your API access token; do not put tokens in result.json")
    result_path = Path(args.result).resolve()
    if result_path.stat().st_size > 1024 * 1024:
        raise ValueError("Result file exceeds 1 MiB")
    result = json.loads(result_path.read_text(encoding="utf-8"))
    allowed = {"schema", "versionId", "manifestHash", "run", "textContent", "artifactPath"}
    if set(result) - allowed or result.get("schema") != "openbenchhub/result/v1":
        raise ValueError("Invalid result schema or unexpected result fields")
    version_id = result["versionId"]
    if not re.fullmatch(r"[0-9a-f-]{36}", version_id):
        raise ValueError("Invalid version ID")
    for field in ("model", "provider", "harness", "harnessVersion"):
        if not isinstance(result.get("run", {}).get(field), str) or not result["run"][field].strip():
            raise ValueError("Fill in the actual run metadata: " + field)
    remote_bytes, _, _ = transport(api + "/api/v1/versions/" + version_id)
    remote = json.loads(remote_bytes)
    if remote.get("manifestHash") != result["manifestHash"] or remote.get("status") != "PUBLISHED":
        raise ValueError("Target server does not have the matching published benchmark")
    artifact_data = None
    if result.get("artifactPath"):
        relative = Path(result["artifactPath"])
        if relative.is_absolute():
            raise ValueError("artifactPath must be relative to result.json")
        artifact = (result_path.parent / relative).resolve()
        if not artifact.is_relative_to(result_path.parent):
            raise ValueError("artifactPath must remain inside the result directory")
        if artifact.stat().st_size > MAX_FILE:
            raise ValueError("Artifact exceeds 20 MiB")
        artifact_data = artifact.read_bytes()
        safe_name(artifact.name)
    signature = hashlib.sha256(rfc8785.dumps({"result": result, "artifactSha256": hashlib.sha256(artifact_data).hexdigest() if artifact_data is not None else None})).hexdigest()
    receipt_path = result_path.with_suffix(".submission-receipt.json")
    receipt = {"api": api, "signature": signature, "idempotencyKey": "cli-" + uuid.uuid4().hex}
    if receipt_path.exists():
        receipt = json.loads(receipt_path.read_text(encoding="utf-8"))
        if receipt.get("api") != api or receipt.get("signature") != signature:
            raise ValueError("An existing submission receipt belongs to different content or another server; use a new result file")
    else:
        write_json(receipt_path, receipt)
    payload = {"manifestHash": result["manifestHash"], "run": result["run"]}
    if artifact_data is not None:
        if "assetId" not in receipt:
            boundary = "obh-" + uuid.uuid4().hex
            data = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"purpose\"\r\n\r\nSUBMISSION\r\n"
                    f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{artifact.name}\"\r\nContent-Type: application/octet-stream\r\n\r\n").encode()
            data += artifact_data + f"\r\n--{boundary}--\r\n".encode()
            raw, _, _ = transport(api + "/api/v1/assets", "POST", data, token, {"Content-Type": "multipart/form-data; boundary=" + boundary})
            receipt["assetId"] = json.loads(raw)["id"]
            write_json(receipt_path, receipt)
        payload["assetId"] = receipt["assetId"]
    else:
        payload["textContent"] = result.get("textContent")
    raw, _, _ = transport(api + "/api/v1/versions/" + version_id + "/submissions", "POST", payload, token, {"Idempotency-Key": receipt["idempotencyKey"]})
    submission = json.loads(raw)
    receipt["submissionId"] = submission["id"]
    write_json(receipt_path, receipt)
    if args.seal:
        raw, _, _ = transport(api + "/api/v1/submissions/" + submission["id"] + "/seal", "POST", token=token)
        submission = json.loads(raw)
    receipt["status"] = submission["status"]
    write_json(receipt_path, receipt)
    print(json.dumps({"submissionId": submission["id"], "status": submission["status"], "provenance": submission["provenance"], "leaderboardEligibility": submission["leaderboardEligibility"]}, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    download = commands.add_parser("fetch", help="Download a fixed benchmark and verify manifest/resources")
    download.add_argument("url")
    download.add_argument("directory")
    download.set_defaults(action=fetch)
    upload = commands.add_parser("submit", help="Upload a result as a private draft; optionally seal it for public display")
    upload.add_argument("result")
    upload.add_argument("--api", required=True)
    upload.add_argument("--seal", action="store_true", help="Publish the immutable community submission")
    upload.set_defaults(action=submit)
    args = parser.parse_args()
    try:
        args.action(args)
    except (ValueError, KeyError, OSError, error.URLError, rfc8785.CanonicalizationError) as ex:
        print("OpenBenchHub: " + str(ex), file=sys.stderr)
        raise SystemExit(1) from None


if __name__ == "__main__":
    main()
