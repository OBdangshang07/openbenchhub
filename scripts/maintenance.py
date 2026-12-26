"""Consistent local backup and isolated restore rehearsal; never overwrites the active database."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import time

ROOT = Path(__file__).resolve().parent.parent
MYSQL_IMAGE = "mysql:8.4@sha256:85b9bf2e29cf836ecb8c2a15a935d4ba0c606631dff1dd79531a11983c638f2a"
COMPOSE = ["docker", "compose"]
ENV_FILE = ROOT / ".env"


def command(args, **kwargs):
    return subprocess.run(args, cwd=ROOT, check=True, **kwargs)


def file_sha256(path):
    digest = hashlib.sha256()
    with Path(path).open('rb') as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def backup():
    configuration = dict(line.split("=", 1) for line in ENV_FILE.read_text(encoding="utf-8").splitlines() if line and not line.startswith("#") and "=" in line)
    if configuration.get("S3_ENABLED", "false").lower() == "true" or os.environ.get("S3_ENABLED", "false").lower() == "true":
        raise ValueError("This script backs up local storage. For S3 use a database snapshot plus a matching versioned bucket backup as described in docs/OPERATIONS.md; a local cache is not a complete backup.")
    parent = (ROOT / ".runtime" / "backups").resolve()
    destination = parent / (datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ") + "-" + secrets.token_hex(3))
    if not destination.is_relative_to(parent) or destination == parent:
        raise ValueError("Invalid backup target")
    destination.mkdir(parents=True, mode=0o700)
    running = command([*COMPOSE, "ps", "--status", "running", "--services"], capture_output=True, text=True).stdout.split()
    paused = [service for service in ("api", "preview", "media-worker") if service in running]
    try:
        if paused:
            command([*COMPOSE, "stop", *paused])
        with (destination / "database.sql").open("wb") as output:
            command([*COMPOSE, "exec", "-T", "mysql", "sh", "-c",
                     'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump -u"$MYSQL_USER" --single-transaction --no-tablespaces --set-gtid-purged=OFF --default-character-set=utf8mb4 "$MYSQL_DATABASE"'], stdout=output)
        with (destination / "assets-index.jsonl").open("wb") as output:
            command([*COMPOSE, "exec", "-T", "mysql", "sh", "-c",
                     'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" --batch --skip-column-names "$MYSQL_DATABASE" -e "SELECT JSON_OBJECT(\'id\',id,\'sha256\',sha256,\'sizeBytes\',size_bytes) FROM assets"'], stdout=output)
        command([*COMPOSE, "cp", "api:/data", str(destination / "assets")])
        metadata = {"createdAt": datetime.now(timezone.utc).isoformat(), "databaseSha256": file_sha256(destination / "database.sql"), "mysqlImage": MYSQL_IMAGE}
        (destination / "metadata.json").write_text(json.dumps(metadata, indent=2), encoding="utf-8")
    finally:
        if paused:
            command([*COMPOSE, "start", *paused])
            # Container addresses can change after restart; validate the API and
            # refresh the gate's DNS before declaring the backup/restoration complete.
            if 'request-gate' in running and 'api' in paused:
                for _ in range(45):
                    probe=subprocess.run([*COMPOSE,'exec','-T','edge','wget','-qO-','http://api:8080/actuator/health'],capture_output=True)
                    if probe.returncode==0 and json.loads(probe.stdout).get('status')=='UP':break
                    time.sleep(2)
                else:raise RuntimeError('API did not recover after backup')
                command([*COMPOSE,'exec','-T','request-gate','nginx','-s','reload'])
                command([*COMPOSE,'exec','-T','edge','wget','-qO-','--header','X-OBH-Client-IP: 127.0.0.1','http://request-gate:8080/api/v1/catalog'],stdout=subprocess.DEVNULL)
    print(destination)


def restore(path):
    source = Path(path).resolve()
    metadata = json.loads((source / "metadata.json").read_text(encoding="utf-8"))
    if file_sha256(source / "database.sql") != metadata["databaseSha256"]:
        raise ValueError("Database backup digest mismatch")
    asset_count = 0
    for line in (source / "assets-index.jsonl").read_text(encoding="utf-8").splitlines():
        asset = json.loads(line)
        if not re.fullmatch(r"[0-9a-f-]{36}", asset["id"]):
            raise ValueError("Invalid backup asset ID")
        blob = (source / "assets" / asset["id"] / "blob").resolve()
        if not blob.is_relative_to(source / "assets") or blob.stat().st_size != asset["sizeBytes"] or file_sha256(blob) != asset["sha256"]:
            raise ValueError("Asset integrity check failed: " + asset["id"])
        asset_count += 1
    container = "openbenchhub-restore-" + secrets.token_hex(6)
    environment = dict(os.environ, MYSQL_ROOT_PASSWORD=secrets.token_hex(32))
    created = False
    try:
        command(["docker", "run", "-d", "--name", container, "--network", "none", "--memory", "768m", "--cpus", "0.75", "--pids-limit", "128", "--security-opt", "no-new-privileges:true",
                 "--label", "io.openbenchhub.purpose=restore-drill", "-e", "MYSQL_ROOT_PASSWORD",
                 "-e", "MYSQL_DATABASE=obh_restore", MYSQL_IMAGE], env=environment, stdout=subprocess.DEVNULL)
        created = True
        for _ in range(60):
            ready = subprocess.run(["docker", "exec", container, "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -h 127.0.0.1 -uroot -N -e "SELECT 1" obh_restore'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            if ready.returncode == 0:
                break
            time.sleep(1)
        else:
            raise RuntimeError("Isolated restore database did not become ready")
        command(["docker", "cp", str(source / "database.sql"), container + ":/tmp/restore.sql"])
        command(["docker", "exec", container, "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot obh_restore < /tmp/restore.sql'])
        result = command(["docker", "exec", container, "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N obh_restore -e "SELECT COUNT(*) FROM assets; SELECT COUNT(*) FROM flyway_schema_history WHERE success=1"'], capture_output=True, text=True)
        counts = result.stdout.split()
        if int(counts[0]) != asset_count or int(counts[1]) < 1:
            raise ValueError("Restored database does not match the asset index or migration history")
        report = {"restored": True, "assetDigestsVerified": asset_count, "successfulMigrations": int(counts[1]), "activeDatabaseModified": False, "testedAt": datetime.now(timezone.utc).isoformat()}
        (source / "restore-report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        print(json.dumps(report, indent=2))
    finally:
        if created:
            command(["docker", "rm", "-f", "-v", container], stdout=subprocess.DEVNULL)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--compose-file', help='Standalone Compose file, e.g. compose.production.yml')
    parser.add_argument('--env-file', default='.env', help='Environment file for the selected Compose deployment')
    parser.add_argument('--project-name', help='Explicit Compose project name; use for an isolated rehearsal')
    sub = parser.add_subparsers(dest="action", required=True)
    sub.add_parser("backup")
    sub.add_parser("restore").add_argument("directory")
    args = parser.parse_args()
    ENV_FILE = (ROOT / args.env_file).resolve()
    if args.compose_file:
        COMPOSE += ['--file', str((ROOT / args.compose_file).resolve())]
    COMPOSE += ['--env-file', str(ENV_FILE)]
    if args.project_name:
        COMPOSE += ['--project-name', args.project_name]
    backup() if args.action == "backup" else restore(args.directory)
