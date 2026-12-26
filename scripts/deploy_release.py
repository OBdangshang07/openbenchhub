"""Linux deployment: verify source manifest, build, fresh backup, activate and verify.

Run on the target host as its deployment account. Credentials stay in shared/production.env.
No database/volume deletion, credential reset, Git reset or test data creation is performed.
"""
import argparse
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import subprocess
import tarfile
import time


def run(args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def output(args, **kwargs):
    return subprocess.check_output(args, **kwargs).decode().strip()


def unchanged_component(release, manifest, previous, previous_manifest, component):
    roots = {'frontend': ('frontend/', 'contracts/'), 'media': ('infra/media-worker/',)}[component]
    files = {'.dockerignore', 'Dockerfile.frontend'} if component == 'frontend' else {'.dockerignore'}
    def selected(source):
        return {item['path']: (item['bytes'], item['sha256']) for item in source['files'] if item['path'] in files or item['path'].startswith(roots)}
    before, after = selected(previous_manifest), selected(manifest)
    required={'.dockerignore','Dockerfile.frontend','frontend/package.json','frontend/package-lock.json'} if component=='frontend' else {'.dockerignore','infra/media-worker/Dockerfile'}
    if not required.issubset(after) or before != after: return False
    for folder in [release, previous]:
        for name, (size, digest) in after.items():
            path = folder/name
            if path.is_symlink() or not path.resolve().is_relative_to(folder.resolve()) or not path.is_file() or path.stat().st_size != size or hashlib.sha256(path.read_bytes()).hexdigest() != digest: return False
    return True


def verify_source(archive, release, digest):
    if hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
        raise ValueError('Release archive SHA256 mismatch')
    with tarfile.open(archive) as package:
        members = package.getmembers()
        names = [m.name for m in members]
        if len(set(names)) != len(names) or any(not m.isfile() for m in members):
            raise ValueError('Invalid archive members')
        encoded = package.extractfile('openbenchhub/RELEASE_MANIFEST.json').read()
        if (release/'RELEASE_MANIFEST.json').read_bytes() != encoded:
            raise ValueError('Prepared manifest differs from verified archive')
        manifest = json.loads(encoded)
        expected = {'openbenchhub/RELEASE_MANIFEST.json'}
        for item in manifest['files']:
            path = release/item['path']
            if path.is_symlink() or not path.resolve().is_relative_to(release.resolve()):
                raise ValueError('Unsafe manifest path')
            name = 'openbenchhub/'+item['path']
            if name in expected:
                raise ValueError('Duplicate manifest path')
            expected.add(name)
            data = path.read_bytes()
            if len(data) != item['bytes'] or hashlib.sha256(data).hexdigest() != item['sha256']:
                raise ValueError('Manifest content mismatch')
        if set(names) != expected:
            raise ValueError('Archive and manifest file lists differ')
    return manifest


def extract(archive, base, digest):
    if hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
        raise ValueError('Release archive SHA256 mismatch')
    match = re.fullmatch(r'openbenchhub-(\d{8}T\d{6}Z)\.tar\.gz', archive.name)
    if not match:
        raise ValueError('Unexpected archive name')
    release = base/'releases'/match[1]
    if release.exists():
        raise ValueError('Release directory already exists; inspect previous attempt before reusing it')
    release.mkdir(parents=True)
    with tarfile.open(archive) as package:
        for member in package.getmembers():
            if not member.isfile() or not member.name.startswith('openbenchhub/'):
                raise ValueError('Archive contains a non-source entry')
            relative = Path(member.name.removeprefix('openbenchhub/'))
            target = release/relative
            if relative.is_absolute() or '..' in relative.parts or not target.resolve().is_relative_to(release.resolve()):
                raise ValueError('Unsafe archive path')
            target.parent.mkdir(parents=True, exist_ok=True)
            if target.exists():
                raise ValueError('Duplicate archive path')
            target.write_bytes(package.extractfile(member).read())
    manifest = verify_source(archive, release, digest)
    (release/'.runtime').symlink_to(base/'shared/runtime', target_is_directory=True)
    return release, manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--archive', required=True)
    parser.add_argument('--sha256', required=True)
    parser.add_argument('--base', default='/opt/openbenchhub')
    parser.add_argument('--registry-ipv4', action='store_true', help='Temporarily use TLS-verified IPv4 registry addresses during build')
    parser.add_argument('--prepare-only', action='store_true')
    parser.add_argument('--reuse-unchanged-images', action='store_true', help='Reuse verified frontend/media images only when their complete source input sets match')
    parser.add_argument('--prepared-release', help='Resume activation of an already built release, still verifying its manifest')
    parser.add_argument('--image-account-quota-bytes',type=int,help='Explicitly update the account storage quota for image-set reservations')
    args = parser.parse_args()
    if args.image_account_quota_bytes is not None and args.image_account_quota_bytes < 3*1024**3:raise ValueError('A 512 MiB image-set upload needs at least 3 GiB account quota including peak reservations')
    base, archive = Path(args.base).resolve(), Path(args.archive).resolve()
    if args.prepared_release:
        release=Path(args.prepared_release).resolve()
        if release.parent != base/'releases': raise ValueError('Prepared release is outside deployment root')
        if archive.name != 'openbenchhub-'+release.name+'.tar.gz': raise ValueError('Prepared release name differs from archive')
        manifest=verify_source(archive, release, args.sha256)
    else:
        release, manifest = extract(archive, base, args.sha256)
    stamp=release.name
    tag='release-'+stamp
    env_path=base/'shared/production.env'
    previous=(base/'current').resolve()
    if previous==release: raise ValueError('Release already active')
    reused=[]
    if not args.prepared_release:
        hosts=Path('/etc/hosts');marker='# obh-build-ipv4-'+stamp
        try:
            if args.registry_ipv4:
                lines=[]
                for host,path in [('auth.docker.io','/token?service=registry.docker.io&scope=repository:docker/dockerfile:pull'),('registry-1.docker.io','/v2/')]:
                    address=output(['curl','-4','-sS','-o','/dev/null','-w','%{remote_ip}','--connect-timeout','10','--max-time','20','https://'+host+path])
                    if ipaddress.ip_address(address).version!=4: raise ValueError('Registry IPv4 unavailable')
                    lines.append(address+' '+host+' '+marker)
                with hosts.open('a') as file:file.write('\n'+'\n'.join(lines)+'\n')
            run(['docker','build','--progress=plain','-t','openbenchhub-api:'+tag,str(release)])
            for component, dockerfile in [('frontend','Dockerfile.frontend'),('media','infra/media-worker/Dockerfile')]:
                previous_receipt=base/'shared/runtime/deployments'/previous.name/'receipt.json'
                old=json.loads(previous_receipt.read_text()) if previous_receipt.is_file() else {}
                expected=old.get('imageIds',{}).get(component)
                prior=json.loads((previous/'RELEASE_MANIFEST.json').read_text()) if (previous/'RELEASE_MANIFEST.json').is_file() else {'files':[]}
                if args.reuse_unchanged_images and expected and re.fullmatch(r'sha256:[0-9a-f]{64}',expected) and unchanged_component(release,manifest,previous,prior,component):
                    current=output(['obh','ps','-q','media-worker' if component=='media' else component])
                    if not current or output(['docker','inspect','--format','{{.Image}}',current])!=expected:raise ValueError('Running component differs from previous receipt; review before reusing '+component)
                    candidate=subprocess.run(['docker','image','inspect','--format','{{.Id}}',expected],capture_output=True,text=True)
                    if candidate.returncode==0 and candidate.stdout.strip()==expected:
                        run(['docker','tag',expected,'openbenchhub-'+component+':'+tag]);reused.append(component);continue
                run(['docker','build','--progress=plain','-f',str(release/dockerfile),'-t','openbenchhub-'+component+':'+tag,str(release)])
            run(['docker','run','--rm','-e','SITE_HOST=example.org','-e','PREVIEW_HOST=preview.example.org','-e','TLS_EMAIL=',
                 '-v',str(release/'infra/Caddyfile')+':/etc/caddy/Caddyfile:ro',
                 'caddy:2.11-alpine@sha256:6aeddd44c3078b0f9a35206472a11420648a79c184603ef95957d0a20044cb2b','caddy','validate','--config','/etc/caddy/Caddyfile'])
            run(['docker','run','--rm','--network','none','--add-host','api:127.0.0.1','--add-host','frontend:127.0.0.1','--add-host','preview:127.0.0.1',
                 '-e','EDGE_IP=172.30.91.2','-e','NGINX_ENVSUBST_FILTER=^EDGE_IP$',
                 '-v',str(release/'infra/request-gate.conf.template')+':/etc/nginx/templates/default.conf.template:ro',
                 'nginx:1.28-alpine@sha256:a8b39bd9cf0f83869a2162827a0caf6137ddf759d50a171451b335cecc87d236','nginx','-t'])
        finally:
            if args.registry_ipv4:hosts.write_text('\n'.join(line for line in hosts.read_text().splitlines() if marker not in line)+'\n')
    image_ids={name:output(['docker','image','inspect','--format','{{.Id}}','openbenchhub-'+name+':'+tag]) for name in ('api','frontend','media')}
    reuse_file=base/'shared/runtime'/('prepared-image-reuse-'+stamp+'.json')
    if not args.prepared_release:reuse_file.write_text(json.dumps(reused))
    elif reuse_file.exists():reused=json.loads(reuse_file.read_text())
    if args.prepare_only:
        print(json.dumps({'preparedRelease':str(release),'archiveSha256':args.sha256,'imageIds':image_ids,'reusedImages':reused,'activated':False}));return
    work=base/'shared/runtime/deployments'/stamp;work.mkdir(parents=True,mode=0o700)
    backup_output=output(['flock','-w','300',str(base/'shared/operations.lock'),'/usr/local/sbin/openbenchhub-backup'])
    paths=[Path(line) for line in backup_output.splitlines() if line.startswith(str(base/'shared/runtime/backups')+'/')]
    if len(paths)!=1 or paths[0].resolve().parent!=(base/'shared/runtime/backups').resolve():raise ValueError('Fresh backup receipt missing')
    metadata=json.loads((paths[0]/'metadata.json').read_text())
    if hashlib.sha256((paths[0]/'database.sql').read_bytes()).hexdigest()!=metadata['databaseSha256']:raise ValueError('Backup digest mismatch')
    old_env=env_path.read_bytes();(work/'production.env.before').write_bytes(old_env);(work/'production.env.before').chmod(0o600)
    def query(sql):return output(['obh','exec','-T','mysql','sh','-c','MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" --batch --skip-column-names "$MYSQL_DATABASE"'],input=sql.encode())
    def immutable():return dict(line.split('\t',1) for line in query("SELECT CONCAT('v:',id),manifest_hash FROM benchmark_versions WHERE manifest_hash IS NOT NULL; SELECT CONCAT('s:',id),content_hash FROM submissions WHERE content_hash IS NOT NULL; SELECT CONCAT('a:',id),sha256 FROM assets;").splitlines())
    before=immutable()
    config=old_env.decode().splitlines();config=[line for line in config if not line.startswith('RELEASE_TAG=')]+['RELEASE_TAG='+tag]
    if args.image_account_quota_bytes is not None:config=[line for line in config if not line.startswith('MAX_USER_STORAGE_BYTES=')]+['MAX_USER_STORAGE_BYTES='+str(args.image_account_quota_bytes)]
    receipt={'release':str(release),'previousRelease':str(previous),'backup':str(paths[0]),'archiveSha256':args.sha256,'verifiedFiles':len(manifest['files']),'imageIds':image_ids,'reusedImages':reused}
    (work/'before.json').write_text(json.dumps(receipt,indent=2))
    next_env=env_path.with_suffix('.next');next_env.write_text('\n'.join(config)+'\n');next_env.chmod(0o600);os.replace(next_env,env_path)
    pending=base/'current-next'
    if pending.exists() or pending.is_symlink():raise ValueError('Pending activation link exists')
    pending.symlink_to(release,target_is_directory=True);os.replace(pending,base/'current')
    try:
        # Apply reviewed database resource/config changes after the fresh backup, before API migration.
        run(['obh','up','-d','--no-deps','--no-build','--pull','never','mysql'])
        for n in range(40):
            check=subprocess.run(['obh','exec','-T','mysql','sh','-c','MYSQL_PWD="$MYSQL_PASSWORD" mysql -h 127.0.0.1 -u"$MYSQL_USER" --batch --skip-column-names "$MYSQL_DATABASE" -e "SELECT 1"'],capture_output=True)
            if check.returncode==0:break
            time.sleep(3)
        else:raise RuntimeError('Database did not become ready after applying configuration')
        run(['obh','up','-d','--no-deps','--no-build','--pull','never','media-worker'])
        for n in range(40):
            result=subprocess.run(['obh','exec','-T','media-worker','python','-c',"import urllib.request; urllib.request.urlopen('http://127.0.0.1:8090/health',timeout=2)"],capture_output=True)
            if result.returncode==0:break
            time.sleep(3)
        else:raise RuntimeError('Image worker did not become healthy')
        run(['obh','up','-d','--no-deps','--no-build','--pull','never','api'])
        for n in range(48):
            result=subprocess.run(['obh','exec','-T','edge','wget','-qO-','http://api:8080/actuator/health'],capture_output=True)
            if result.returncode==0 and json.loads(result.stdout).get('status')=='UP':break
            time.sleep(5)
        else:raise RuntimeError('API did not become healthy')
        run(['obh','up','-d','--no-deps','--no-build','--pull','never','--force-recreate','frontend','preview'])
        for n in range(20):
            check=subprocess.run(['obh','exec','-T','edge','wget','-qO-','http://frontend:8080/healthz'],capture_output=True)
            if check.returncode==0:break
            time.sleep(2)
        else:raise RuntimeError('Frontend did not become healthy')
        run(['obh','exec','-T','preview','nginx','-s','reload'])
        # The gate resolves the current upstream addresses at startup; recreate it
        # after the API/frontend/preview containers and before changing ingress.
        run(['obh','up','-d','--no-deps','--no-build','--pull','never','--force-recreate','request-gate'])
        for n in range(20):
            check=subprocess.run(['obh','exec','-T','request-gate','wget','-qO-','http://127.0.0.1:8083/healthz'],capture_output=True)
            if check.returncode==0:break
            time.sleep(2)
        else:raise RuntimeError('Request gate did not become healthy')
        run(['obh','up','-d','--no-deps','--no-build','--pull','never','--force-recreate','edge'])
        for n in range(20):
            check=subprocess.run(['obh','exec','-T','edge','wget','-qO-','--header','X-OBH-Client-IP: 127.0.0.1','http://request-gate:8080/api/v1/catalog'],capture_output=True)
            if check.returncode==0:break
            time.sleep(2)
        else:raise RuntimeError('Request gate could not reach the active API')
        run(['python3',str(release/'scripts/install_observability.py')])
        after=immutable()
        if any(after.get(key)!=value for key,value in before.items()):raise ValueError('An existing immutable digest changed; investigate before further changes')
        for name,expected in image_ids.items():
            container=output(['obh','ps','-q','media-worker' if name=='media' else name])
            if output(['docker','inspect','--format','{{.Image}}',container])!=expected:raise ValueError('Running image differs from prepared image: '+name)
        receipt.update(health='UP',immutableRecordsPreserved=len(before),schemaVersion=query('SELECT MAX(version+0) FROM flyway_schema_history WHERE success=1'))
        (work/'receipt.json').write_text(json.dumps(receipt,indent=2));print(json.dumps(receipt,indent=2))
    except BaseException:
        (work/'failure.json').write_text(json.dumps(receipt|{'action':'Inspect and repair forward; no business data restored automatically'},indent=2));raise


if __name__=='__main__':main()
