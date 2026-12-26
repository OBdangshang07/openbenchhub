"""Real image-set/CLI verification on the isolated local MySQL API, never production."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import uuid
from urllib import request, error
import zipfile
from PIL import Image, ImageDraw, PngImagePlugin

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/multimodal-check'
sys.path.insert(0,str(ROOT/'tools/obh-cli'))
import obh_images
import obh_agent

def api(base,path,method='GET',data=None,token=None,status=200):
    headers={'Content-Type':'application/json','Idempotency-Key':'mm-'+uuid.uuid4().hex}
    if token:headers['Authorization']='Bearer '+token
    encoded=None if data is None else json.dumps(data).encode()
    try:
        with request.urlopen(request.Request(base+path,data=encoded,headers=headers,method=method),timeout=60) as r:
            assert r.status==status,(path,r.status,status)
            return json.load(r) if r.status!=204 else None
    except error.HTTPError as e:
        if e.code==status:return None
        raise RuntimeError((path,e.code,e.read().decode())) from e

def prepare():
    WORK.mkdir(parents=True,exist_ok=True)
    small=WORK/'small';small.mkdir(exist_ok=True)
    for n,color in enumerate(['#b74b38','#3f748b','#65814b']):
        file=small/f'fixture-{n+1}.png'
        if not file.exists():
            image=Image.new('RGB',(1000,700),'#f4efe3');draw=ImageDraw.Draw(image)
            draw.rounded_rectangle((90,90,910,610),radius=80,fill=color)
            draw.ellipse((330,180,670,520),fill='#f4efe3');draw.text((420,335),f'TEST {n+1}',fill=color)
            metadata=PngImagePlugin.PngInfo();metadata.add_text('Author','PRIVATE-MODEL-IDENTITY-FIXTURE')
            image.save(file,pnginfo=metadata)
    large=WORK/'large';large.mkdir(exist_ok=True)
    for n in range(20):
        file=large/f'noise-{n+1:02}.png'
        if not file.exists() or file.stat().st_size>25*1024*1024:
            Image.frombytes('RGB',(3000,2870),os.urandom(3000*2870*3)).save(file,compress_level=0)
        assert file.stat().st_size<=25*1024*1024
    total=sum(f.stat().st_size for f in large.glob('*.png'))
    assert 490*1024*1024<total<512*1024*1024
    print(json.dumps({'prepared':True,'syntheticOnly':True,'images':20,'sourceBytes':total,'MiB':total/1048576}),flush=True)

def verify(base,large=False,many=False):
    from urllib.parse import urlsplit
    assert urlsplit(base).hostname in ('127.0.0.1','localhost'),'Verification only accepts isolated loopback API'
    WORK.mkdir(parents=True,exist_ok=True)
    private=WORK/'accounts.json'
    if private.exists():accounts=json.loads(private.read_text())
    else:
        accounts={}
        for role in ['author','runner','voter','admin']:
            login='mm_'+role+'_'+uuid.uuid4().hex[:8];password=uuid.uuid4().hex
            session=api(base,'/api/v1/auth/register','POST',{'login':login,'password':password,'displayName':'多模态隔离验收用户'},status=201)
            accounts[role]={'login':login,'password':password,'token':session['accessToken'],'id':session['user']['id']}
        sql="UPDATE user_accounts SET role='ADMIN' WHERE id='"+accounts['admin']['id']+"';"
        subprocess.run(['docker','compose','--profile','test','exec','-T','test-db','sh','-c','MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE"'],input=sql.encode(),cwd=ROOT,check=True,stdout=subprocess.DEVNULL)
        private.write_text(json.dumps(accounts),'utf-8')
    token=accounts['author']['token'];runner=accounts['runner']['token'];admin=accounts['admin']['token']
    report={'syntheticOnly':True,'productionTouched':False}
    if many:
        folder=WORK/'five-hundred';folder.mkdir(exist_ok=True)
        data=(WORK/'small/fixture-1.png').read_bytes()
        for n in range(500):(folder/f'{n:04}.png').write_bytes(data)
        asset=obh_images.upload_images(base,runner,folder,'SUBMISSION',WORK/'five-hundred.receipt.json')
        manifest=api(base,'/api/v1/assets/'+asset['id']+'/images',token=runner)
        assert len(manifest['items'])==500
        report.update(looseImages=500,uploadedSuccessfully=True,oneAsset=True,originalHashesVerified=all(i['sha256']==hashlib.sha256(data).hexdigest() for i in manifest['items']))
        (WORK/'five-hundred-verification.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(json.dumps(report),flush=True);return
    if large:
        folder=WORK/'large';receipt=WORK/'large.receipt.json';files,descriptors=obh_images.image_files(folder)
        if not receipt.exists():
            key='large-'+uuid.uuid4().hex
            session=obh_agent.json_request(base,'/api/v1/image-uploads','POST',{'purpose':'RESOURCE','files':descriptors},token,key)
            prefix='/api/v1/image-uploads/'+session['id']
            for part in range(2):
                with files[0][0].open('rb') as f:f.seek(part*obh_images.CHUNK);block=f.read(obh_images.CHUNK)
                from obh_cli import transport
                transport(base+prefix+f'/files/0/parts/{part}','PUT',block,token,{'Content-Type':'application/octet-stream'})
            obh_agent.write_json(receipt,{'api':base,'ownerId':accounts['author']['id'],'signature':obh_images.source_signature(folder),'purpose':'RESOURCE','key':key,'uploadId':session['id']})
            print('Interrupted after two real 8 MiB chunks; durable receipt saved.',flush=True)
        saved=json.loads(receipt.read_text());resumed=api(base,'/api/v1/image-uploads/'+saved['uploadId'],token=token)
        assert len(resumed['parts'])>=2
        started=time.monotonic();asset=obh_images.upload_images(base,token,folder,'RESOURCE',receipt)
        manifest=api(base,'/api/v1/assets/'+asset['id']+'/images',token=token)
        assert len(manifest['items'])==20
        for item in manifest['items']:assert item['sha256']==obh_images.digest_file(folder/item['filename'])
        api(base,'/api/v1/assets/'+asset['id']+'/images',status=404)
        with request.urlopen(request.Request(base+'/api/v1/assets/'+asset['id']+'/download',headers={'Authorization':'Bearer '+token}),timeout=60) as r:
            digest=hashlib.sha256();count=0
            for block in iter(lambda:r.read(65536),b''):count+=len(block);digest.update(block)
        assert count==asset['sizeBytes'] and digest.hexdigest()==asset['sha256']
        report.update(largeSourceBytes=sum(f.stat().st_size for f,_ in files),archiveBytes=asset['sizeBytes'],imageCount=20,resumedChunks=2,allOriginalHashesVerified=True,archiveHashVerified=True,privateBeforePublish=True,elapsedSeconds=round(time.monotonic()-started,2))
        (WORK/'large-verification.json').write_text(json.dumps(report,indent=2),'utf-8');print(json.dumps(report),flush=True);return
    # Separate small, clearly synthetic fixtures for real UI and protocol checks.
    assets={}
    for name,owner,purpose in [('inputs',token,'RESOURCE'),('output',runner,'SUBMISSION'),('other',token,'SUBMISSION')]:
        assets[name]=obh_images.upload_images(base,owner,WORK/'small',purpose,WORK/(name+'.receipt.json'))
    def create(task,resources,mode):
        spec={'title':'多模态验收样例 · '+task,'category':'MULTIMODAL','prompt':'Describe the dominant color. This is an isolated synthetic validation fixture.','resourceIds':resources,'vision':{'task':task,'datasetMode':'PER_IMAGE' if mode=='IMAGE_ANSWERS' else 'GROUP'},'evaluation':{'mode':mode}}
        draft=api(base,'/api/v1/benchmarks','POST',{'spec':spec},token,201)
        if mode=='IMAGE_ANSWERS':api(base,'/api/v1/versions/'+draft['id']+'/image-key','PUT',{'answers':{'case-0001':['red'],'case-0002':['blue'],'case-0003':['green']},'caseSensitive':False},token,204)
        api(base,'/api/v1/versions/'+draft['id']+'/request-review','POST',token=token)
        return api(base,'/api/v1/admin/versions/'+draft['id']+'/review','POST',{'approve':True},admin)
    def submit(version,output=None,answers=None,owner=runner):
        body={'manifestHash':version['manifestHash'],'run':{'model':'Synthetic Validation Model'}}
        if output:body['assetId']=output['id']
        if answers:body['textContent']=json.dumps(answers)
        s=api(base,'/api/v1/versions/'+version['id']+'/submissions','POST',body,owner,201)
        return api(base,'/api/v1/submissions/'+s['id']+'/seal','POST',token=owner)
    understanding=create('IMAGE_UNDERSTANDING',[assets['inputs']['id']],'IMAGE_ANSWERS')
    partial=submit(understanding,answers={'case-0001':'red'})
    ev=api(base,'/api/v1/submissions/'+partial['id']+'/evaluations')[0]
    assert ev['status']=='PARTIAL' and ev['details']['coverage']==1/3
    editing=create('IMAGE_EDIT',[assets['inputs']['id']],'HUMAN_PAIRWISE')
    edited=submit(editing,assets['output'])
    # Change another output so content de-duplication permits an actual anonymous comparison.
    different=WORK/'different';different.mkdir(exist_ok=True)
    Image.new('RGB',(1000,700),'#66734c').save(different/'different.png')
    other=obh_images.upload_images(base,token,different,'SUBMISSION',WORK/'different.receipt.json')
    other_sub=submit(editing,other,owner=token)
    pair=api(base,'/api/v1/versions/'+editing['id']+'/pairs','POST',token=accounts['voter']['token'])
    encoded=json.dumps(pair)
    for identifier in [edited['id'],other_sub['id'],assets['output']['id'],'fixture-','PRIVATE-MODEL']:assert identifier not in encoded
    # Sanitized display omits author metadata, but original bytes match exactly.
    item=api(base,'/api/v1/assets/'+assets['output']['id']+'/images')['items'][0]
    with request.urlopen(base+'/api/v1/assets/'+assets['output']['id']+'/images/'+item['id']+'/display') as r:display=r.read()
    assert b'PRIVATE-MODEL-IDENTITY-FIXTURE' not in display
    with request.urlopen(base+'/api/v1/assets/'+assets['output']['id']+'/images/'+item['id']+'/original') as r:original=r.read()
    assert hashlib.sha256(original).hexdigest()==item['sha256'] and b'PRIVATE-MODEL-IDENTITY-FIXTURE' in original
    generation=create('IMAGE_GENERATION',[],'HUMAN_RUBRIC');generated=submit(generation,assets['output'])
    report.update(privateAnswers=True,partialCoverage=ev['details']['coverage'],blindIdentityOmitted=True,metadataRemovedFromDisplay=True,originalMetadataPreserved=True,understanding=understanding,editing=editing,generation=generation,edited=edited,generated=generated,partial=partial,pair=pair)
    (WORK/'fixtures.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf-8')
    print(json.dumps({k:v for k,v in report.items() if isinstance(v,(bool,float))}),flush=True)

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('action',choices=['prepare','verify','large','many']);parser.add_argument('--api',default='http://127.0.0.1:18084');args=parser.parse_args()
    if args.action=='prepare':prepare()
    else:verify(args.api,args.action=='large',args.action=='many')
