"""Read-only Linux production preflight; refuse a backup before it stops services."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

MIB = 1024 ** 2
GIB = 1024 ** 3


def output(args):
    return subprocess.check_output(args, text=True, stderr=subprocess.DEVNULL, timeout=30).strip()


def capacity_report(asset_bytes, database_bytes, free_bytes, reserve_bytes=GIB):
    if min(asset_bytes, database_bytes, free_bytes, reserve_bytes) < 0:
        raise ValueError('Capacity values must not be negative')
    # Include expanded previews, copy overhead and a SQL dump allowance; retain live-write space.
    required = (asset_bytes * 5 + 3) // 4 + database_bytes * 2 + 64 * MIB + reserve_bytes
    return {'status': 'READY' if free_bytes >= required else 'INSUFFICIENT_SPACE',
            'assetBytes': asset_bytes, 'databaseBytes': database_bytes,
            'freeBytes': free_bytes, 'requiredBytes': required, 'reserveBytes': reserve_bytes}


def check(backup_root, reserve_bytes=GIB):
    backup_root = Path(backup_root).resolve(strict=True)
    if not backup_root.is_dir():
        raise ValueError('Backup root must be an existing directory')
    ids = output(['obh', 'ps', '--all', '--quiet', 'api']).splitlines()
    if len(ids) != 1 or not re.fullmatch(r'[0-9a-f]{12,64}', ids[0]):
        raise ValueError('Expected one existing API container')
    # Only inspect mount metadata; never inspect or print container environment variables.
    mounts = json.loads(output(['docker', 'inspect', '--format', '{{json .Mounts}}', ids[0]]))
    sources = [Path(item['Source']) for item in mounts
               if item.get('Destination') == '/data' and item.get('Type') in ('volume', 'bind')]
    if len(sources) != 1 or not sources[0].is_absolute() or not sources[0].is_dir():
        raise ValueError('Expected an accessible local asset volume')
    asset_bytes = max(int(output(['du', '-sb', str(sources[0])]).split()[0]),
                      int(output(['du', '-sB1', str(sources[0])]).split()[0]))
    # Password expansion stays inside the existing MySQL container, never in output/argv on the host.
    database_bytes = int(output(['obh', 'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" --batch --skip-column-names '
        '"$MYSQL_DATABASE" -e "SELECT COALESCE(SUM(DATA_LENGTH + INDEX_LENGTH),0) '
        'FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()"']))
    return capacity_report(asset_bytes, database_bytes, shutil.disk_usage(backup_root).free, reserve_bytes)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--backup-root', default='/opt/openbenchhub/shared/runtime/backups')
    parser.add_argument('--reserve-bytes', type=int, default=GIB)
    parser.add_argument('--state-file', default='/opt/openbenchhub/shared/operations-state/backup-capacity.json')
    args = parser.parse_args()
    try:
        report = check(args.backup_root, args.reserve_bytes)
    except Exception:
        # Diagnostics must not accidentally echo subprocess credentials or private configuration.
        print('Backup capacity check failed; backup was not started.', file=sys.stderr)
        return 75
    report['checkedAt'] = datetime.now(timezone.utc).isoformat()
    try:
        target = Path(args.state_file)
        target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
        pending = target.with_suffix('.next')
        descriptor = os.open(pending, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(descriptor, 'w', encoding='utf-8') as file:
            json.dump(report, file, indent=2)
        os.replace(pending, target)
    except OSError:
        pass  # A full disk must still refuse the backup, even if no status file can be written.
    print(json.dumps(report), file=sys.stderr)
    return 0 if report['status'] == 'READY' else 75


if __name__ == '__main__':
    raise SystemExit(main())
