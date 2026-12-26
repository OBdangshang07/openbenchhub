"""Install project operations units on the authorized production host; preserve private config."""
import json,os,subprocess,sys
from pathlib import Path


def run(args):return subprocess.run(args,check=True)


def install_capacity_guard(release,shared,wrapper=Path('/usr/local/sbin/openbenchhub-backup')):
    guard=shared/'maintenance/backup_capacity_check.py'
    marker='python3 /opt/openbenchhub/shared/maintenance/backup_capacity_check.py'
    anchor='python3 scripts/maintenance.py --compose-file compose.production.yml --env-file /opt/openbenchhub/shared/production.env --project-name openbenchhub backup'
    original=wrapper.read_bytes()
    text=original.decode()
    if text.splitlines().count(anchor)!=1:
        raise ValueError('Review customized backup wrapper before installing capacity guard')
    guard.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
    pending=guard.with_suffix('.next');pending.write_bytes((release/'scripts/backup_capacity_check.py').read_bytes());pending.chmod(0o600);os.replace(pending,guard)
    if marker not in text.splitlines():
        backup=guard.parent/'backup-wrapper.before-capacity-guard'
        if not backup.exists():backup.write_bytes(original);backup.chmod(0o600)
        pending=wrapper.with_suffix('.next');pending.write_text(text.replace(anchor,marker+'\n'+anchor),encoding='utf-8');pending.chmod(wrapper.stat().st_mode&0o777);os.replace(pending,wrapper)


def main():
    if sys.platform != 'linux' or os.geteuid() != 0:
        raise SystemExit('Run as the deployment administrator on the Linux server')
    base=Path('/opt/openbenchhub');release=(base/'current').resolve();shared=base/'shared'
    if release.parent != base/'releases' or not (release/'RELEASE_MANIFEST.json').is_file():
        raise SystemExit('Expected a verified active OpenBenchHub release')
    config=shared/'operations.json'
    if not config.exists():
        config.write_bytes((release/'infra/operations.example.json').read_bytes());config.chmod(0o600)
    cfg=json.loads(config.read_text())
    if Path(cfg['backupRoot']).resolve()!=shared/'runtime/backups':
        raise SystemExit('Review nonstandard backup root before installing timers')
    install_capacity_guard(release,shared)
    units=['openbenchhub-monitor','openbenchhub-offsite','openbenchhub-restore']
    for unit in units:
        for suffix in ['service','timer']:
            name=unit+'.'+suffix;destination=Path('/etc/systemd/system')/name
            destination.write_bytes((release/'infra'/name).read_bytes());destination.chmod(0o644)
    run(['systemctl','daemon-reload'])
    # Prove the replacement works before disabling the existing daily timer.
    for unit in ['openbenchhub-offsite','openbenchhub-restore','openbenchhub-monitor']:
        run(['systemctl','start',unit+'.service'])
    run(['systemctl','enable','--now',*[unit+'.timer' for unit in units]])
    run(['systemctl','disable','--now','openbenchhub-backup.timer'])
    run(['systemctl','list-timers','--all','openbenchhub-*','--no-pager'])
    print(json.dumps({'installed':units,'offsiteConfigured':bool(cfg.get('resticEnvFile')),'webhookConfigured':bool(cfg.get('webhookFile')),'oldBackupExecutablePreserved':True}))


if __name__=='__main__':main()
