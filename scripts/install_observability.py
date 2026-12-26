"""Install local evidence/health checks without changing backup or external delivery services."""
import json
import os
from pathlib import Path
import subprocess
import sys


def main():
    if sys.platform!='linux' or os.geteuid()!=0:raise SystemExit('Run on the authorized Linux deployment host')
    base=Path('/opt/openbenchhub');release=(base/'current').resolve();shared=base/'shared'
    if release.parent!=base/'releases' or not (release/'RELEASE_MANIFEST.json').is_file():raise ValueError('Verified active release required')
    path=shared/'operations.json'
    if not path.exists():path.write_bytes((release/'infra/operations.example.json').read_bytes());path.chmod(0o600)
    original=path.read_bytes();cfg=json.loads(original)
    if Path(cfg['stateDirectory']).resolve()!=shared/'operations-state':raise ValueError('Review a nonstandard operations state directory')
    receipt=shared/'runtime/observability'/release.name;receipt.mkdir(parents=True,exist_ok=True,mode=0o700)
    previous=receipt/'operations.before.json'
    if not previous.exists():previous.write_bytes(original);previous.chmod(0o600)
    cfg.update(internalHealthCommand=['docker','exec','openbenchhub-edge-1','wget','-qO-','http://api:8080/actuator/health'],
               failureThreshold=2,recoveryThreshold=2,webhookRetrySeconds=120,healthTimeoutSeconds=5,
               telemetryLogDirectory='/var/lib/docker/volumes/openbenchhub_caddy-data/_data/security',
               telemetryInterfaces=['eth0'],telemetryGateStatus=True)
    # Do not enable, invent, replace or test external destinations.
    pending=path.with_suffix('.next');pending.write_text(json.dumps(cfg,indent=2));pending.chmod(0o600);os.replace(pending,path)
    for unit in ['openbenchhub-monitor','openbenchhub-telemetry']:
        for suffix in ['service','timer']:
            target=Path('/etc/systemd/system')/(unit+'.'+suffix)
            backup=receipt/target.name
            if target.exists() and not backup.exists():backup.write_bytes(target.read_bytes())
            target.write_bytes((release/'infra'/target.name).read_bytes());target.chmod(0o644)
    subprocess.run(['systemctl','daemon-reload'],check=True)
    for unit in ['openbenchhub-monitor','openbenchhub-telemetry']:
        subprocess.run(['systemctl','enable','--now',unit+'.timer'],check=True,capture_output=True)
        subprocess.run(['systemctl','start',unit+'.service'],check=True,capture_output=True)
    report={'localChecksInstalled':True,'minuteTelemetryEnabled':True,'externalDestinationChanged':False,
            'alertingConfigured':bool(cfg.get('webhookFile')),'backupTimersChanged':False}
    (receipt/'receipt.json').write_text(json.dumps(report,indent=2));print(json.dumps(report))


if __name__=='__main__':main()
