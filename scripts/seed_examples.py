"""Publish labelled starter definitions and a resource example; creates no model runs or scores."""
import json
from pathlib import Path
from urllib import request
import uuid

ROOT = Path(__file__).resolve().parent.parent
API = "http://localhost:18080"
config = dict(line.split("=", 1) for line in (ROOT / ".env").read_text(encoding="utf-8").splitlines() if line and not line.startswith("#"))


def call(path, method="GET", body=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    with request.urlopen(request.Request(API + path, data=data, headers=headers, method=method), timeout=30) as response:
        raw = response.read()
        return json.loads(raw) if raw else None


token = call("/api/v1/auth/login", "POST", {"login": config["BOOTSTRAP_ADMIN_LOGIN"], "password": config["BOOTSTRAP_ADMIN_PASSWORD"]})["accessToken"]
existing = set()
page = 0
while True:
    batch = call(f"/api/v1/me/versions?page={page}&size=100", token=token)
    existing.update((v["slug"], v["number"]) for v in batch["items"])
    if page + 1 >= batch["totalPages"]:
        break
    page += 1
for path in sorted((ROOT / "examples" / "benchmarks").glob("*.json")):
    definition = json.loads(path.read_text(encoding="utf-8"))
    if (definition["slug"], definition["number"]) in existing:
        print("Preserved existing definition: " + definition["slug"])
        continue
    if any(slug == definition["slug"] for slug, _ in existing):
        version = call("/api/v1/benchmarks/" + definition["slug"] + "/versions", "POST", {"number": definition["number"], "spec": definition["spec"]}, token)
    else:
        version = call("/api/v1/benchmarks", "POST", definition, token)
    grader_path = ROOT / "examples" / "graders" / (definition["slug"] + ".json")
    if grader_path.exists():
        call("/api/v1/versions/" + version["id"] + "/grader", "PUT", json.loads(grader_path.read_text(encoding="utf-8")), token)
    if definition["spec"]["evaluation"]["mode"] == "NUMERIC_EXACT":
        call("/api/v1/versions/" + version["id"] + "/numeric-key", "PUT", {"expected": "42", "absoluteTolerance": "0.001", "relativeTolerance": "0"}, token)
    call("/api/v1/versions/" + version["id"] + "/request-review", "POST", token=token)
    published = call("/api/v1/admin/versions/" + version["id"] + "/review", "POST", {"approve": True, "note": "本地功能示例；不是经过正式质量审核的测试集合。"}, token)
    print("Published starter definition: " + published["fixedUrl"])

if not any(slug == "example-resource-integrity" for slug, _ in existing):
    boundary = "obh-" + uuid.uuid4().hex
    material = "完全虚构的示例材料：材料 A：第一季度收入 100 万元；第二季度收入 120 万元。材料 B：目前没有毛利、成本或留存数据。".encode("utf-8")
    payload = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"purpose\"\r\n\r\nRESOURCE\r\n"
               f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"material.txt\"\r\nContent-Type: text/plain\r\n\r\n").encode() + material + f"\r\n--{boundary}--\r\n".encode()
    req = request.Request(API + "/api/v1/assets", data=payload, method="POST", headers={"Authorization": "Bearer " + token, "Content-Type": "multipart/form-data; boundary=" + boundary})
    with request.urlopen(req, timeout=30) as response:
        asset = json.load(response)
    definition = json.loads((ROOT / "examples" / "benchmarks" / "research-fixed-material.json").read_text(encoding="utf-8"))
    definition["slug"] = "example-resource-integrity"
    definition["spec"]["title"] = "资源下载与摘要校验（示例）"
    definition["spec"]["prompt"] = "读取附件 material.txt，用不超过 300 中文字区分可支持的结论与尚不能判断的事项。按材料 A、B 注明依据，不得编造外部资料。"
    definition["spec"]["resourceIds"] = [asset["id"]]
    version = call("/api/v1/benchmarks", "POST", definition, token)
    call("/api/v1/versions/" + version["id"] + "/request-review", "POST", token=token)
    published = call("/api/v1/admin/versions/" + version["id"] + "/review", "POST", {"approve": True, "note": "附带真实资源文件的本地示例；不包含模型成绩。"}, token)
    print("Published resource example: " + published["fixedUrl"])
