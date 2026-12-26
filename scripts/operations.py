"""Configurable backup retention, encrypted offsite copies and transition-only monitoring.

Configuration and restic credentials belong outside the release tree. No shell is used.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
import urllib.request


def run(args, env=None):
    result = subprocess.run(args, env=env, capture_output=True, text=True, timeout=3600)
    if result.returncode:
        # Tool output can contain repository credentials; retain only the executable and status.
        raise RuntimeError(f'{Path(args[0]).name} failed ({result.returncode})')
    return result.stdout


def write_json(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    pending = path.with_suffix('.next')
    pending.write_text(json.dumps(data, indent=2), encoding='utf-8')
    pending.chmod(0o600)
    os.replace(pending, path)


def append_history(directory, stem, data, maximum=1024*1024, keep=8):
    """Bounded private records; only this writer's regular files may be pruned."""
    directory = Path(directory).resolve()
    directory.mkdir(parents=True, exist_ok=True, mode=0o700)
    if not re.fullmatch(r'[a-z-]+', stem) or not 2 <= keep <= 32 or not 65536 <= maximum <= 8*1024*1024:
        raise ValueError('Invalid history budget')
    encoded = (json.dumps(data, separators=(',', ':'), ensure_ascii=False)+'\n').encode()
    if len(encoded) > min(maximum, 65536):
        raise ValueError('History record exceeds its bounded budget')
    pattern = re.compile(re.escape(stem)+r'-\d{8}T\d{12}Z\.jsonl')
    files = sorted(p for p in directory.iterdir() if pattern.fullmatch(p.name) and p.is_file() and not p.is_symlink())
    target = files[-1] if files and files[-1].stat().st_size+len(encoded) <= maximum else directory/(stem+'-'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')+'.jsonl')
    if target.is_symlink() or target.resolve().parent != directory:
        raise ValueError('Unsafe history target')
    descriptor = os.open(target, os.O_WRONLY|os.O_APPEND|os.O_CREAT, 0o600)
    try:
        os.write(descriptor, encoded)
    finally:
        os.close(descriptor)
    if target not in files:
        files.append(target)
    for old in sorted(files)[:-keep]:
        if old.resolve().parent != directory or old.is_symlink():
            raise ValueError('Unsafe history retention target')
        old.unlink()


def snapshots(root):
    root = root.resolve()
    return sorted((p for p in root.iterdir() if p.is_dir() and not p.is_symlink()
                   and (p/'metadata.json').is_file() and (p/'database.sql').is_file()),
                  key=lambda p: p.name, reverse=True) if root.exists() else []


def validate_backup(source):
    metadata = json.loads((source/'metadata.json').read_text(encoding='utf-8'))
    if hashlib.sha256((source/'database.sql').read_bytes()).hexdigest() != metadata['databaseSha256']:
        raise ValueError('Backup database digest mismatch')
    assets = (source/'assets').resolve()
    for line in (source/'assets-index.jsonl').read_text(encoding='utf-8').splitlines():
        item = json.loads(line)
        if not re.fullmatch(r'[0-9a-f-]{36}', item['id']):
            raise ValueError('Invalid backup asset ID')
        blob = (assets/item['id']/'blob').resolve()
        if not blob.is_relative_to(assets) or not blob.is_file() or blob.stat().st_size != item['sizeBytes']:
            raise ValueError('Backup asset is missing or incomplete')
        digest = hashlib.sha256()
        with blob.open('rb') as file:
            for chunk in iter(lambda: file.read(1024*1024), b''):
                digest.update(chunk)
        if digest.hexdigest() != item['sha256']:
            raise ValueError('Backup asset digest mismatch')
    return metadata


def restic(cfg, arguments):
    env = os.environ.copy()
    credentials = json.loads(Path(cfg['resticEnvFile']).read_text(encoding='utf-8'))
    if not credentials.get('RESTIC_REPOSITORY') or not (credentials.get('RESTIC_PASSWORD_FILE') or credentials.get('RESTIC_PASSWORD')):
        raise ValueError('Restic repository and password file are required')
    if any(not key.startswith(('RESTIC_', 'AWS_', 'AZURE_', 'B2_', 'GOOGLE_', 'RCLONE_')) for key in credentials):
        raise ValueError('Unexpected restic environment key')
    env.update(credentials)
    return run([*cfg.get('resticCommand', ['restic']), *arguments], env)


def backup(cfg):
    root = Path(cfg['backupRoot']).resolve()
    output = run(cfg['backupCommand'])
    paths = [Path(line.strip()).resolve() for line in output.splitlines() if line.strip().startswith(str(root))]
    if len(paths) != 1 or paths[0].parent != root or paths[0].is_symlink():
        raise ValueError('Backup command did not return one contained snapshot directory')
    source = paths[0]
    validate_backup(source)
    offsite = 'NOT_CONFIGURED'
    if cfg.get('resticEnvFile'):
        tag, host = cfg['backupTag'], cfg['backupHost']
        restic(cfg, ['backup', '--tag', tag, '--host', host, str(source)])
        restic(cfg, ['check'])
        restic(cfg, ['forget', '--tag', tag, '--host', host, '--group-by', 'host,tags',
                     '--keep-daily', '7', '--keep-weekly', '4', '--keep-monthly', '6', '--prune'])
        offsite = 'VERIFIED'
    # Local pruning only after a successful new backup and, if configured, verified remote copy.
    keep = max(2, int(cfg.get('localKeep', 7)))
    for old in snapshots(root)[keep:]:
        if old.resolve().parent != root or old == source or old.is_symlink():
            raise ValueError('Unsafe retention target')
        shutil.rmtree(old)
    receipt = {'createdAt': datetime.now(timezone.utc).isoformat(), 'backup': str(source), 'offsite': offsite}
    write_json(Path(cfg['stateDirectory'])/'backup.json', receipt)
    return receipt


def restore_drill(cfg):
    root = Path(cfg['backupRoot']).resolve()
    candidates = snapshots(root)
    if not candidates:
        raise ValueError('No complete local backup')
    source = candidates[0]
    validate_backup(source)
    # maintenance.py restore creates only an isolated, network-disabled disposable MySQL.
    run([*cfg['restoreCommand'], str(source)])
    report = json.loads((source/'restore-report.json').read_text(encoding='utf-8'))
    if not report.get('restored') or report.get('activeDatabaseModified') is not False:
        raise ValueError('Restore verification failed')
    write_json(Path(cfg['stateDirectory'])/'restore.json', report)
    return report


def monitor(cfg):
    checks = {}
    urls = cfg.get('healthUrls', {'http': cfg.get('healthUrl')})
    if not isinstance(urls, dict) or not 1 <= len(urls) <= 3 or any(not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,31}', key) for key in urls):
        raise ValueError('Expected one to three named health endpoints')
    for name, endpoint in urls.items():
        target = endpoint if isinstance(endpoint, dict) else {'url': endpoint}
        expected = int(target.get('expectedStatus', 200))
        try:
            request = urllib.request.Request(target['url'], headers={'User-Agent': 'OpenBenchHub-Monitor/1.0'})
            with urllib.request.urlopen(request, timeout=min(8, max(1, int(cfg.get('healthTimeoutSeconds', 5))))) as response:
                checks[name] = 'UP' if response.status == expected else 'DOWN'
        except urllib.error.HTTPError as ex:
            checks[name] = 'UP' if ex.code == expected else 'DOWN'
        except Exception:
            checks[name] = 'DOWN'
    if cfg.get('internalHealthCommand'):
        try:
            response = subprocess.run(cfg['internalHealthCommand'], capture_output=True, timeout=5)
            checks['internalHttp'] = 'UP' if response.returncode == 0 and len(response.stdout) <= 65536 and json.loads(response.stdout).get('status') == 'UP' else 'DOWN'
        except Exception:
            checks['internalHttp'] = 'DOWN'
    if cfg.get('backupRoot'):
        available = snapshots(Path(cfg['backupRoot']))
        age = time.time() - (available[0]/'metadata.json').stat().st_mtime if available else float('inf')
        checks['backup'] = 'UP' if age < int(cfg.get('backupMaxAgeHours', 30))*3600 else 'STALE'
    if cfg.get('diskPath'):
        total, used, free = shutil.disk_usage(cfg['diskPath'])
        checks['disk'] = 'UP' if used/total < float(cfg.get('diskWarningRatio', 0.85)) else 'LOW_SPACE'
    if cfg.get('resticEnvFile'):
        receipt_file = Path(cfg['stateDirectory'])/'backup.json'
        receipt = json.loads(receipt_file.read_text(encoding='utf-8')) if receipt_file.exists() else {}
        try:
            age = time.time()-datetime.fromisoformat(receipt['createdAt']).timestamp()
            valid = receipt.get('offsite') == 'VERIFIED' and age < int(cfg.get('backupMaxAgeHours', 30))*3600
        except (KeyError, ValueError):
            valid = False
        checks['offsite'] = 'UP' if valid else 'STALE'
    state_file = Path(cfg['stateDirectory'])/'monitor.json'
    previous = json.loads(state_file.read_text(encoding='utf-8')) if state_file.exists() else {}
    status = 'UP' if all(value == 'UP' for value in checks.values()) else 'DEGRADED'
    # Keep observed health separate from debounce/notification state.
    failures, recoveries, stable = {}, {}, {}
    failure_threshold = min(10, max(1, int(cfg.get('failureThreshold', 1))))
    recovery_threshold = min(10, max(1, int(cfg.get('recoveryThreshold', 1))))
    for key, value in checks.items():
        failures[key] = min(10, previous.get('consecutiveFailures', {}).get(key, 0)+1) if value != 'UP' else 0
        recoveries[key] = min(10, previous.get('consecutiveRecoveries', {}).get(key, 0)+1) if value == 'UP' else 0
        old = previous.get('alertChecks', previous.get('checks', {})).get(key, 'UP')
        stable[key] = value if (failures[key] >= failure_threshold or recoveries[key] >= recovery_threshold) else old
    alert_status = 'UP' if all(value == 'UP' for value in stable.values()) else 'DEGRADED'
    changed = previous.get('notifiedChecks') != stable and (previous.get('checks') is not None or alert_status != 'UP')
    notified = previous.get('notifiedChecks', stable if alert_status == 'UP' else None)
    delivery = 'NOT_CONFIGURED' if not cfg.get('webhookFile') else 'UNCHANGED'
    attempted = previous.get('lastDeliveryAttemptAt', 0)
    retry_ready = time.time()-attempted >= max(0, min(3600, int(cfg.get('webhookRetrySeconds', 0))))
    if changed and cfg.get('webhookFile') and retry_ready:
        hook = json.loads(Path(cfg['webhookFile']).read_text(encoding='utf-8'))
        from urllib.parse import urlparse
        uri = urlparse(hook['url'])
        if uri.scheme != 'https' and uri.hostname not in ('localhost', '127.0.0.1', '::1'):
            raise ValueError('External webhooks require HTTPS')
        payload = json.dumps({'text': f'OpenBenchHub {alert_status}', 'status': alert_status, 'checks': stable}).encode()
        request = urllib.request.Request(hook['url'], data=payload, headers={'Content-Type': 'application/json', **hook.get('headers', {})})
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, req, fp, code, msg, headers, newurl): return None
        attempted = time.time()
        try:
            with urllib.request.build_opener(NoRedirect).open(request, timeout=10) as response:
                if not 200 <= response.status < 300:
                    raise ValueError('Delivery rejected')
            notified, delivery = stable, 'SENT'
        except Exception:
            delivery = 'FAILED'
    scope = 'HEALTHY' if status == 'UP' else 'UNCLASSIFIED'
    if 'internalHttp' in checks:
        public_down = any(value != 'UP' for key, value in checks.items() if key in urls)
        scope = 'PUBLIC_PATH_FAILED' if public_down and checks['internalHttp'] == 'UP' else 'INTERNAL_SERVICE_FAILED' if checks['internalHttp'] != 'UP' else 'LOCAL_RESOURCE_FAILED' if status != 'UP' else 'HEALTHY'
    state = {'checkedAt': datetime.now(timezone.utc).isoformat(), 'status': status, 'checks': checks,
             'notifiedChecks': notified, 'delivery': delivery, 'alertingConfigured': bool(cfg.get('webhookFile')),
             'alertChecks': stable, 'consecutiveFailures': failures, 'consecutiveRecoveries': recoveries,
             'lastDeliveryAttemptAt': attempted, 'suspectedScope': scope}
    write_json(state_file, state)
    append_history(Path(cfg['stateDirectory'])/'history', 'monitor', state)
    return state


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', required=True)
    parser.add_argument('action', choices=['backup', 'restore-drill', 'monitor', 'check-offsite'])
    args = parser.parse_args()
    config = json.loads(Path(args.config).read_text(encoding='utf-8'))
    if args.action == 'check-offsite':
        restic(config, ['check', '--read-data-subset=10%'])
        result = {'offsite': 'VERIFIED_SAMPLE'}
    else:
        result = {'backup': backup, 'restore-drill': restore_drill, 'monitor': monitor}[args.action](config)
    print(json.dumps(result, ensure_ascii=False))
