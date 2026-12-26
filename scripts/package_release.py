"""Package the current working source, including untracked implementation, without runtime data."""
from datetime import datetime, timezone
import hashlib
import io
import json
from pathlib import Path
import tarfile

ROOT = Path(__file__).resolve().parent.parent
DIRECTORIES = ['src','frontend','contracts','tools/obh-cli','worker','infra','scripts','docs','examples','.github']
ROOT_FILES = ['pom.xml','Dockerfile','Dockerfile.frontend','Dockerfile.local','compose.yml','compose.production.yml','.dockerignore','.gitignore','.env.production.example','AGENTS.md','README.md']
EXCLUDED = {'.git','.runtime','node_modules','dist','target','__pycache__','.pytest_cache','.idea'}


def allowed(path):
    relative=path.relative_to(ROOT)
    return not (any(part in EXCLUDED or part.endswith('.egg-info') for part in relative.parts)
                or (path.name.startswith('.env') and not path.name.endswith('.example'))
                or path.suffix in ['.pyc','.log','.key','.pem','.p12','.pfx']
                or path.is_symlink())


def main():
    files={ROOT/name for name in ROOT_FILES if (ROOT/name).is_file()}
    for folder in DIRECTORIES:
        # Prune caches before walking: no traversal of node_modules or private runtime directories.
        import os
        for current,folders,names in os.walk(ROOT/folder,followlinks=False):
            folders[:]=[name for name in folders if name not in EXCLUDED and not name.endswith('.egg-info') and not (Path(current)/name).is_symlink()]
            files.update(Path(current)/name for name in names if allowed(Path(current)/name))
    stamp=datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    destination=ROOT/'.runtime/releases'/('openbenchhub-'+stamp+'.tar.gz')
    destination.parent.mkdir(parents=True,exist_ok=True)
    manifest=[]
    with tarfile.open(destination,'w:gz') as archive:
        for path in sorted(files):
            relative=path.relative_to(ROOT).as_posix()
            if not allowed(path):raise ValueError('Excluded release path: '+relative)
            data=path.read_bytes()
            manifest.append({'path':relative,'bytes':len(data),'sha256':hashlib.sha256(data).hexdigest()})
            archive.add(path,arcname='openbenchhub/'+relative,recursive=False)
        encoded=json.dumps({'createdAt':stamp,'files':manifest},ensure_ascii=False,indent=2).encode()
        entry=tarfile.TarInfo('openbenchhub/RELEASE_MANIFEST.json')
        entry.size=len(encoded)
        archive.addfile(entry,io.BytesIO(encoded))
    digest=hashlib.sha256(destination.read_bytes()).hexdigest()
    destination.with_suffix(destination.suffix+'.sha256').write_text(digest+'  '+destination.name+'\n',encoding='utf-8')
    print(json.dumps({'archive':str(destination),'sha256':digest,'files':len(files),'containsBusinessData':False},ensure_ascii=False))


if __name__=='__main__':main()
