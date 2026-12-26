"""Local, isolated checks: alert transitions/retries, retention containment, digest failures."""
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import tempfile
import threading
import sys
import operations


def main():
    state = {'healthy': True, 'alerts': [], 'reject': False}
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args): pass
        def do_GET(self):
            self.send_response(200 if state['healthy'] else 503)
            self.end_headers()
        def do_POST(self):
            payload = self.rfile.read(int(self.headers['Content-Length']))
            if not state['reject']: state['alerts'].append(json.loads(payload))
            self.send_response(503 if state['reject'] else 200)
            self.end_headers()
    server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    root = Path(__file__).resolve().parent.parent
    runtime = root/'.runtime'
    runtime.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='operations-test-', dir=runtime) as directory:
        work = Path(directory)
        hook = work/'hook.json'
        hook.write_text(json.dumps({'url': f'http://127.0.0.1:{server.server_port}/hook'}))
        cfg = {'stateDirectory': str(work/'state'), 'healthUrl': f'http://127.0.0.1:{server.server_port}/', 'webhookFile': str(hook)}
        operations.monitor(cfg)
        assert not state['alerts']
        state['healthy'] = False
        assert operations.monitor(cfg)['delivery'] == 'SENT'
        operations.monitor(cfg)
        assert len(state['alerts']) == 1
        state['healthy'], state['reject'] = True, True
        assert operations.monitor(cfg)['delivery'] == 'FAILED'
        state['reject'] = False
        assert operations.monitor(cfg)['delivery'] == 'SENT'
        assert len(state['alerts']) == 2 and state['alerts'][-1]['status'] == 'UP'
        backup_root = work/'backups'
        backup_root.mkdir()
        for n in range(4):
            source = backup_root/f'2026010{n+1}T000000Z-test'
            source.mkdir()
            (source/'database.sql').write_bytes(b'isolated backup')
            (source/'assets-index.jsonl').write_text('')
            (source/'metadata.json').write_text(json.dumps({'databaseSha256': hashlib.sha256(b'isolated backup').hexdigest()}))
        untouched = backup_root/'unrelated'
        untouched.mkdir()
        (untouched/'keep.txt').write_text('not a backup')
        latest = sorted(backup_root.glob('2026*'))[-1]
        cfg.update(backupRoot=str(backup_root), localKeep=2, backupCommand=[sys.executable, '-c', f'print({str(latest)!r})'])
        assert operations.backup(cfg)['offsite'] == 'NOT_CONFIGURED'
        assert len(operations.snapshots(backup_root)) == 2 and (untouched/'keep.txt').exists()
        cfg['resticEnvFile'] = 'configured-but-not-connected'
        assert operations.monitor(cfg)['checks']['offsite'] == 'STALE'
        cfg.pop('resticEnvFile')
        (latest/'database.sql').write_bytes(b'corrupt')
        try: operations.backup(cfg)
        except ValueError: pass
        else: raise AssertionError('Corruption accepted')
        assert len(operations.snapshots(backup_root)) == 2
    server.shutdown()
    report = {'alertTransitions': True, 'unchangedSilence': True, 'deliveryRetry': True, 'retentionContainment': True, 'digestFailureStopsPruning': True, 'configuredOffsiteRequiresVerifiedReceipt': True, 'externalServicesUsed': False}
    (runtime/'operations-check.json').write_text(json.dumps(report, indent=2))
    print(json.dumps(report))


if __name__ == '__main__': main()
