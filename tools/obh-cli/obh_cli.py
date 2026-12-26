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
import unicodedata

import rfc8785

MAX_FILE = 50 * 1024 * 1024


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
    all_headers = {"Accept": "*/*", "User-Agent": "OpenBenchHub-CLI/0.4.1"}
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
        try:
            raw = ex.read(4096)
        finally:
            ex.close()
        try:
            body = json.loads(raw)
            message = f"{body.get('code', 'HTTP_ERROR')}: {body.get('message', '')}"
        except (ValueError, AttributeError):
            message = "Server rejected the request"
        if ex.code == 429:
            delay = ex.headers.get("Retry-After", "") if ex.headers else ""
            if re.fullmatch(r"[0-9]{1,7}", delay) and int(delay) > 0:
                message += f" (retry after {int(delay)} seconds; keep your receipt and rerun the same command)"
        raise ValueError(f"HTTP {ex.code}: {message}") from None


def write_json(path, value):
    path = Path(path)
    temporary = path.with_name(path.name + ".tmp-" + uuid.uuid4().hex)
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temporary.replace(path)


def safe_name(value):
    if (not isinstance(value, str) or not value or len(value.encode('utf-16-le'))//2 > 160
            or value != value.strip() or value.startswith('.') or value.endswith('.')
            or any(c in '/\\:<>"|?*' or unicodedata.category(c) in ('Cc', 'Cf', 'Cs') for c in value)
            or re.fullmatch(r'CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]', value.split('.', 1)[0].upper())):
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
    if destination.exists() and not getattr(args, 'resume', False):
        raise ValueError("Destination already exists; choose a new workspace to avoid overwriting files")
    resources = manifest.get("resources", [])
    if len(resources) > 20:
        raise ValueError("Resource count exceeds 20")
    seen = set()
    for item in resources:
        name = safe_name(item["filename"])
        key = unicodedata.normalize('NFC', name).casefold()
        if (key in seen and not manifest.get('multimodal')) or origin(item["url"]) != origin(url):
            raise ValueError("Duplicate resource or cross-origin resource URL")
        if not re.fullmatch(r"[0-9a-f]{64}", item["sha256"]) or not 0 < item["sizeBytes"] <= (514*1024*1024 if manifest.get('multimodal') else MAX_FILE):
            raise ValueError("Invalid resource size or digest")
        seen.add(key)
    if destination.exists() and (not (destination/'benchmark.json').exists() or (destination/'benchmark.json').read_bytes()!=raw):
        raise ValueError('Resume directory belongs to another benchmark')
    destination.mkdir(parents=True, exist_ok=True)
    (destination / "benchmark.json").write_bytes(raw)
    (destination / "resources").mkdir(exist_ok=True)
    from obh_images import stream_download
    for item in resources:
        folder = destination / 'resources'
        if manifest.get('multimodal'):
            if not re.fullmatch(r'[0-9a-f-]{36}',item.get('id','')): raise ValueError('Invalid resource ID')
            folder = folder / item['id']
        stream_download(item['url'],folder/item['filename'],item['sizeBytes'],item['sha256'])
    fixed = url.removesuffix("/benchmark.json")
    instruction, _, _ = transport(fixed + "/agent.md")
    (destination / "agent.md").write_bytes(instruction)
    template, _, _ = transport(fixed + "/result-template.json")
    result = json.loads(template)
    if result.get("versionId") != manifest["versionId"] or result.get("manifestHash") != digest:
        raise ValueError("Result template does not match the downloaded benchmark")
    if not (destination / 'result.json').exists(): write_json(destination / "result.json", result)
    write_json(destination / "fetch-receipt.json", {"manifestUrl": url, "manifestHash": digest, "versionId": manifest["versionId"], "resourcesVerified": len(resources)})
    print(f"Downloaded {manifest['id']}@{manifest['version']} to {destination}")
    print("Task files are inert. Configure your agent and sandbox, then fill in result.json with the actual run.")


def validate_run(run):
    if not isinstance(run, dict):
        raise ValueError("run must be an object; use an empty object for unknown settings")
    if run.get("model") is not None and (not isinstance(run["model"], str) or len(run["model"]) > 160):
        raise ValueError("The optional model name must contain at most 160 characters")
    known = {"model", "provider", "harness", "harnessVersion", "notes", "reasoningEffort", "attempts", "humanEdited", "networkUsed", "durationSeconds", "totalTokens"}
    if set(run) - known:
        raise ValueError("Unexpected run metadata fields")
    for field, maximum in [("provider", 100), ("harness", 100), ("harnessVersion", 100), ("notes", 4000), ("reasoningEffort", 80)]:
        if run.get(field) is not None and (not isinstance(run[field], str) or len(run[field]) > maximum):
            raise ValueError("Invalid optional run metadata: " + field)
    for field, minimum, maximum in [("attempts", 1, 10000), ("durationSeconds", 0, 604800), ("totalTokens", 0, 100000000)]:
        if run.get(field) is not None and (type(run[field]) is not int or not minimum <= run[field] <= maximum):
            raise ValueError("Invalid optional run measurement: " + field)
    for field in ["humanEdited", "networkUsed"]:
        if run.get(field) is not None and type(run[field]) is not bool:
            raise ValueError("Use true, false or null for " + field)


def confirm_reasoning(args, result, result_path):
    """Accept optional declared settings. The uploader confirms metadata on the website."""
    effort = getattr(args, 'reasoning_effort', None)
    unknown = getattr(args, 'reasoning_unknown', False)
    existing = result['run'].get('reasoningEffort')
    if effort is not None:
        if not effort.strip() or len(effort) > 80:
            raise ValueError('--reasoning-effort must be a nonempty actual setting of at most 80 characters')
        if existing and existing.strip() != effort.strip():
            raise ValueError('--reasoning-effort conflicts with result.json; verify the actual setting first')
        result['run']['reasoningEffort'] = effort.strip()
        write_json(result_path, result)
        return
    if existing and existing.strip():
        if unknown:
            raise ValueError('--reasoning-unknown conflicts with the reasoningEffort already recorded')
        return
    return


def submit(args):
    api = args.api.rstrip("/")
    origin(api)
    if parse.urlsplit(api).path not in {"", "/"}:
        raise ValueError("--api must be the API origin without a path")
    from obh_agent import get_token, json_request, api_origin
    api = api_origin(api)
    token = get_token(api)
    owner = json_request(api, "/api/v1/auth/me", token=token)["id"]
    result_path = Path(args.result).resolve()
    if result_path.stat().st_size > 1024 * 1024:
        raise ValueError("Result file exceeds 1 MiB")
    result = json.loads(result_path.read_text(encoding="utf-8"))
    allowed = {"schema", "versionId", "manifestHash", "run", "textContent", "artifactPath", "modelIdentityId"}
    if set(result) - allowed or result.get("schema") != "openbenchhub/result/v1":
        raise ValueError("Invalid result schema or unexpected result fields")
    version_id = result["versionId"]
    if not re.fullmatch(r"[0-9a-f-]{36}", version_id):
        raise ValueError("Invalid version ID")
    validate_run(result.get("run"))
    confirm_reasoning(args, result, result_path)
    remote_bytes, _, _ = transport(api + "/api/v1/versions/" + version_id)
    remote = json.loads(remote_bytes)
    if remote.get("manifestHash") != result["manifestHash"] or remote.get("status") != "PUBLISHED":
        raise ValueError("Target server does not have the matching published benchmark")
    artifact_data = None
    image_artifact = False
    if result.get("artifactPath"):
        relative = Path(result["artifactPath"])
        if relative.is_absolute():
            raise ValueError("artifactPath must be relative to result.json")
        artifact = (result_path.parent / relative).resolve()
        if not artifact.is_relative_to(result_path.parent):
            raise ValueError("artifactPath must remain inside the result directory")
        image_artifact = remote.get('spec', {}).get('output', {}).get('kind') == 'IMAGE_SET'
        if not image_artifact and artifact.stat().st_size > MAX_FILE:
            raise ValueError("Artifact exceeds 50 MiB")
        if not image_artifact: artifact_data = artifact.read_bytes()
        safe_name(artifact.name)
    from obh_images import source_signature, upload_images
    artifact_hash = source_signature(artifact) if image_artifact else hashlib.sha256(artifact_data).hexdigest() if artifact_data is not None else None
    signature = hashlib.sha256(rfc8785.dumps({"result": result, "artifactSha256": artifact_hash})).hexdigest()
    receipt_path = result_path.with_suffix(".submission-receipt.json")
    receipt = {"api": api, "ownerId": owner, "signature": signature, "idempotencyKey": "cli-" + uuid.uuid4().hex}
    if receipt_path.exists():
        receipt = json.loads(receipt_path.read_text(encoding="utf-8"))
        if receipt.get("api") != api or receipt.get("signature") != signature:
            raise ValueError("An existing submission receipt belongs to different content or another server; use a new result file")
        if receipt.get("ownerId", owner) != owner:
            raise ValueError("Submission receipt belongs to another account; use a new result file")
    else:
        write_json(receipt_path, receipt)
    payload = {"manifestHash": result["manifestHash"], "run": result["run"]}
    if result.get("modelIdentityId"):
        if not isinstance(result["modelIdentityId"], str) or not re.fullmatch(r"[0-9a-f-]{36}", result["modelIdentityId"]):
            raise ValueError("Invalid modelIdentityId; use obh models resolve to find a matching identity")
        payload["modelIdentityId"] = result["modelIdentityId"]
    if image_artifact:
        if 'assetId' not in receipt:
            asset = upload_images(api, token, artifact, 'SUBMISSION', result_path.with_suffix('.image-upload-receipt.json'))
            receipt['assetId'] = asset['id']; write_json(receipt_path, receipt)
        payload['assetId'] = receipt['assetId']
    elif artifact_data is not None:
        if "assetId" not in receipt:
            boundary = "obh-" + uuid.uuid4().hex
            data = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"purpose\"\r\n\r\nSUBMISSION\r\n"
                    f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{artifact.name}\"\r\nContent-Type: application/octet-stream\r\n\r\n").encode()
            data += artifact_data + f"\r\n--{boundary}--\r\n".encode()
            raw, _, _ = transport(api + "/api/v1/assets", "POST", data, token, {"Content-Type": "multipart/form-data; boundary=" + boundary, "Idempotency-Key": receipt["idempotencyKey"] + "-asset"})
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
    receipt.pop("reasoningEffortConfirmed", None)
    receipt["modelMetadata"] = submission.get("modelMetadata")
    receipt["reasoningEffort"] = submission.get("run", {}).get("reasoningEffort")
    write_json(receipt_path, receipt)
    info = json_request(api, "/api/v1/agent/client")
    link = info["frontendBaseUrl"] + "/submissions/" + submission["id"]
    pending = bool((submission.get("modelMetadata") or {}).get("pending", False))
    print(json.dumps({"submissionId": submission["id"], "submissionUrl": link, "editUrl": link + "#model-metadata",
        "status": submission["status"], "published": submission["status"] == "SEALED", "metadataPending": pending,
        "nextAction": "Open editUrl to confirm model information and inspect the artifact" if pending else "Inspect the artifact on the website",
        "provenance": submission["provenance"], "leaderboardEligibility": submission["leaderboardEligibility"],
        "modelIdentity": submission.get("modelIdentity"), "modelMetadata": submission.get("modelMetadata"),
        "reasoningEffort": receipt["reasoningEffort"] or "unknown"}, ensure_ascii=False, indent=2))


def models(args):
    from obh_agent import api_origin, json_request
    api = api_origin(args.api)
    if args.model_command == "search":
        query = {"q": args.query, "page": args.page, "size": 20}
        path = "/api/v1/model-identities"
    else:
        query = {"name": args.name, "provider": args.provider}
        if args.model_id:
            query["modelIdentityId"] = args.model_id
        path = "/api/v1/model-identities/resolve"
    result = json_request(api, path + "?" + parse.urlencode(query))
    print(json.dumps(result, ensure_ascii=False, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    from obh_agent import add_commands
    add_commands(commands)
    from obh_images import add_commands as add_image_commands
    add_image_commands(commands)
    model_parser = commands.add_parser("models", help="Search canonical model identities or resolve a declared model name")
    model_commands = model_parser.add_subparsers(dest="model_command", required=True)
    search = model_commands.add_parser("search")
    search.add_argument("query")
    search.add_argument("--api", required=True)
    search.add_argument("--page", type=int, default=0)
    search.set_defaults(action=models)
    resolve = model_commands.add_parser("resolve")
    resolve.add_argument("name")
    resolve.add_argument("--provider", default="")
    resolve.add_argument("--model-id")
    resolve.add_argument("--api", required=True)
    resolve.set_defaults(action=models)
    download = commands.add_parser("fetch", help="Download a fixed benchmark and verify manifest/resources")
    download.add_argument("url")
    download.add_argument("directory")
    download.add_argument('--resume', action='store_true', help='Resume streaming downloads into the same verified benchmark workspace')
    download.set_defaults(action=fetch)
    upload = commands.add_parser("submit", help="Upload a result as a private draft; optionally seal it for public display")
    upload.add_argument("result")
    upload.add_argument("--api", required=True)
    upload.add_argument("--publish", "--seal", dest="seal", action="store_true", help="Publish the artifact. Model information can be corrected on the website")
    reasoning = upload.add_mutually_exclusive_group()
    reasoning.add_argument('--reasoning-effort', help='Optional reasoning setting to prefill for website confirmation')
    reasoning.add_argument('--reasoning-unknown', action='store_true', help='Leave the reasoning setting unknown for website confirmation')
    upload.set_defaults(action=submit)
    args = parser.parse_args()
    try:
        args.action(args)
    except (ValueError, KeyError, OSError, error.URLError, rfc8785.CanonicalizationError) as ex:
        print("OpenBenchHub: " + str(ex), file=sys.stderr)
        raise SystemExit(1) from None


if __name__ == "__main__":
    main()
