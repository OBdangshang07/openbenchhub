"""No deployment occurs: verify archive/source binding and reject source or manifest tampering."""
import hashlib,io,json,tarfile,tempfile
from pathlib import Path
from deploy_release import verify_source,unchanged_component


def main():
    root=Path(__file__).resolve().parent.parent/'.runtime';root.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='release-check-',dir=root) as directory:
        base=Path(directory);release=base/'release';release.mkdir();data=b'isolated source'
        manifest={'files':[{'path':'source.txt','bytes':len(data),'sha256':hashlib.sha256(data).hexdigest()}]}
        encoded=json.dumps(manifest).encode();archive=base/'source.tar.gz'
        (release/'source.txt').write_bytes(data);(release/'RELEASE_MANIFEST.json').write_bytes(encoded)
        with tarfile.open(archive,'w:gz') as package:
            for name,content in [('source.txt',data),('RELEASE_MANIFEST.json',encoded)]:
                member=tarfile.TarInfo('openbenchhub/'+name);member.size=len(content);package.addfile(member,io.BytesIO(content))
        digest=hashlib.sha256(archive.read_bytes()).hexdigest()
        assert verify_source(archive,release,digest)==manifest
        for path,changed in [('source.txt',b'changed'),('RELEASE_MANIFEST.json',b'{"files":[]}')]:
            original=(release/path).read_bytes();(release/path).write_bytes(changed)
            try:verify_source(archive,release,digest)
            except ValueError:pass
            else:raise AssertionError('Source tampering accepted: '+path)
            (release/path).write_bytes(original)
        try:verify_source(archive,release,'0'*64)
        except ValueError:pass
        else:raise AssertionError('Wrong archive digest accepted')
        current,previous=base/'component-current',base/'component-previous'
        records=[]
        for name in ['.dockerignore','Dockerfile.frontend','frontend/package.json','frontend/package-lock.json','frontend/app.js']:
            content=('isolated '+name).encode()
            for folder in [current,previous]:
                target=folder/name;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(content)
            records.append({'path':name,'bytes':len(content),'sha256':hashlib.sha256(content).hexdigest()})
        metadata={'files':records}
        assert unchanged_component(current,metadata,previous,metadata,'frontend')
        (previous/'frontend/app.js').write_text('tampered runtime source')
        assert not unchanged_component(current,metadata,previous,metadata,'frontend')
        assert not unchanged_component(current,{'files':records[:-1]},previous,metadata,'frontend')
    print(json.dumps({'sourceArchiveBinding':True,'changedSourceRejected':True,'changedManifestRejected':True,'wrongArchiveRejected':True,'componentReuseRequiresVerifiedIdenticalInputs':True,'deploymentPerformed':False}))


if __name__=='__main__':main()
