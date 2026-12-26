"""Clearly labelled synthetic mobile fixtures on the dedicated test MySQL API only."""
from pathlib import Path
import json,subprocess,uuid,requests,os
import community_comparison_check as isolated
isolated.API='http://127.0.0.1:18086'
api=isolated.api

ROOT=Path(__file__).resolve().parent.parent
POLISH=os.environ.get('OBH_FIXTURE_PROFILE')=='polish'
WORK=ROOT/('.runtime/comprehensive-polish-20260925' if POLISH else '.runtime/mobile-rework-20260925')

def fixtures():
    container=json.loads(subprocess.check_output(['docker','inspect','openbenchhub-polish-api' if POLISH else 'obh-mobile-api'],text=True))[0]
    if POLISH:
        assert container['Config']['Labels'].get('io.openbenchhub.purpose')=='comprehensive-isolated-check'
        assert any(v.startswith('DB_URL=') and '/openbenchhub_polish_20260925?' in v for v in container['Config']['Env'])
        assert any(p['HostPort']=='18086' and p['HostIp']=='127.0.0.1' for p in container['NetworkSettings']['Ports']['8080/tcp'])
    else:
        assert any(v.startswith('TEST_DB_URL=') and '/openbenchhub_test?' in v for v in container['Config']['Env'])
        assert '--spring.config.additional-location=file:/workspace/src/test/resources/application-test.yml' in container['Config']['Cmd']
    saved=WORK/'fixtures.json'
    if saved.exists():return json.loads(saved.read_text(encoding='utf-8'))
    stamp=uuid.uuid4().hex[:8];password='synthetic-mobile-check-only'
    credentials=json.loads((WORK/'isolated-config.json').read_text()) if POLISH else {'login':'mobile_check_owner','password':password}
    root=api('/api/v1/auth/login',body={'login':credentials['login'],'password':credentials['password']});root['password']=credentials['password']
    def account(label):
        u=api('/api/v1/auth/register',body={'login':'mobile_'+label+'_'+stamp,'password':password,'displayName':'移动布局测试用户 '+label});u['password']=password;return u
    author=account('author');reviewer=account('reviewer');admin=root['accessToken'];owner=author['accessToken']
    model=api('/api/v1/admin/model-identities',admin,{'displayName':'移动验收 Atlas '+stamp,'manufacturer':'合成数据·非真实模型','revision':'1','variant':'test','description':'隔离移动端验收数据，不代表模型能力。','note':'Synthetic mobile fixture'})
    versions={};submissions={}
    longtext='## 移动端阅读验收\n\n这是隔离测试内容，并非模型测评。'+('这里展示足够长的中文说明，检查换行、段落与按钮是否适合手机阅读。'*6)+'\n\n```python\n'+('long_identifier_'*20)+' = 42\n```\n\n$$ x^2 + y^2 = z^2 $$\n'
    def create(category,static=False):
        spec={'title':category+' · 移动端合成基准：长标题与单手操作检查 '+stamp,'category':category,'summary':'仅用于布局验收，没有真实模型调用。','prompt':longtext,'tags':['synthetic-mobile-fixture'],'evaluation':{'mode':'HUMAN_RUBRIC','criteria':[{'id':'quality','label':'合成验收评分','weight':100,'description':'Synthetic layout fixture only'}]}}
        spec['output']={'kind':'STATIC_SITE' if static else 'TEXT','requiredFiles':['index.html'] if static else []}
        v=api('/api/v1/benchmarks',owner,{'spec':spec});api('/api/v1/versions/'+v['id']+'/request-review',owner,method='POST');return api('/api/v1/admin/versions/'+v['id']+'/review',admin,{'approve':True})
    def submit(v,index,html=False):
        body={'manifestHash':v['manifestHash'],'run':{'model':model['displayName'],'provider':'Synthetic','harness':'Mobile fixture','harnessVersion':'1','attempts':1,'networkUsed':False,'humanEdited':False,'notes':'合成移动布局测试，无真实模型调用'}}
        if html:
            content=('<!doctype html><html lang="zh"><meta name="viewport" content="width=device-width,initial-scale=1"><title>隔离测试作品</title><style>body{font:18px system-ui;margin:20px;background:#f7f1e5}button{padding:16px}</style><h1>移动预览 '+str(index)+'</h1><p>用于真实浏览器交互验收。</p><button onclick="this.textContent=\'已点击\'">测试按钮</button></html>').encode()
            r=requests.post('http://127.0.0.1:18086/api/v1/assets',headers={'Authorization':'Bearer '+owner},data={'purpose':'SUBMISSION'},files={'file':('mobile-fixture.html',content,'text/html')},timeout=20);assert r.status_code==201,r.text
            body['assetId']=r.json()['id']
        else:body['textContent']=longtext+'\n\n第 '+str(index)+' 份隔离作品。'
        s=api('/api/v1/versions/'+v['id']+'/submissions',owner,body);s=api('/api/v1/submissions/'+s['id']+'/seal',owner,method='POST')
        api('/api/v1/admin/submissions/'+s['id']+'/rubric-reviews',admin,{'status':'COMPLETED','ratings':{'quality':{'score':70+index,'evidence':'Synthetic layout score; no model evaluated'}},'note':'隔离布局验收合成评分'})
        return s
    for category in ['FRONTEND','BACKEND','MATH','ALGORITHM','RESEARCH','WRITING']:
        v=create(category,category=='FRONTEND');versions[category]=v;submissions[category]=[submit(v,n,category=='FRONTEND') for n in [1,2]]
    suite=api('/api/v1/suites',owner,{'title':'六领域移动布局合成测试 '+stamp,'slug':'mobile-suite-'+stamp,'number':'1.0.0','minimumRuns':3,'members':[{'versionId':v['id'],'weight':1} for v in versions.values()]})
    api('/api/v1/suites/'+suite['id']+'/request-review',owner,method='POST');suite=api('/api/v1/admin/suites/'+suite['id']+'/review',admin,{'approve':True,'note':'Synthetic isolated mobile layout fixture'})
    draft=api('/api/v1/benchmarks',owner,{'spec':{'title':'移动端草稿 '+stamp,'category':'WRITING','prompt':longtext}})
    collection=api('/api/v1/collections',owner,{'slug':'mobile-collection-'+stamp,'title':'移动端测试专题 '+stamp,'description':'隔离布局测试内容','versionIds':[v['id'] for v in versions.values()]});api('/api/v1/admin/collections/'+collection['id']+'/publish',admin,method='POST')
    result={'synthetic':True,'modelCalls':0,'admin':root,'author':author,'reviewer':reviewer,'versions':versions,'submissions':submissions,'suite':suite,'draft':draft,'collection':collection,'model':model}
    saved.write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');return result

def ranked_fixtures():
    f=fixtures()  # Includes the isolated MySQL/container guard, even with saved fixtures.
    if f.get('rankedFixture'):return f
    admin=f['admin']['accessToken'];stamp=uuid.uuid4().hex[:8]
    third=api('/api/v1/auth/register',body={'login':'mobile_rank_'+stamp,'password':'synthetic-mobile-check-only','displayName':'移动验收第三贡献者'})
    for n,contributor in enumerate([f['author'],f['reviewer'],third]):
        for v in f['versions'].values():
            if v['spec']['output']['kind']=='STATIC_SITE':
                # Assets are owned by the uploader; give each contributor an isolated copy.
                content=b'<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><p>Synthetic mobile ranking fixture. No model call.</p>'
                r=requests.post('http://127.0.0.1:18086/api/v1/assets',headers={'Authorization':'Bearer '+contributor['accessToken']},data={'purpose':'SUBMISSION'},files={'file':('rank-fixture.html',content,'text/html')},timeout=20);assert r.status_code==201,r.text
                body={'assetId':r.json()['id']}
            else:body={'textContent':'隔离移动端榜单合成测试，未调用真实模型。'}
            body.update({'manifestHash':v['manifestHash'],'modelIdentityId':f['model']['id'],'run':{'model':f['model']['displayName'],'provider':'Synthetic','harness':'Mobile fixture','harnessVersion':'1','attempts':1,'networkUsed':False,'humanEdited':False,'durationSeconds':1,'totalTokens':1,'notes':'Synthetic layout telemetry, not an actual model run'}})
            s=api('/api/v1/versions/'+v['id']+'/submissions',contributor['accessToken'],body)
            api('/api/v1/submissions/'+s['id']+'/seal',contributor['accessToken'],method='POST')
            api('/api/v1/admin/submissions/'+s['id']+'/rubric-reviews',admin,{'status':'COMPLETED','ratings':{'quality':{'score':70+n,'evidence':'Synthetic layout score, no real model evaluated'}},'note':'隔离测试合成评分'})
    for v in f['versions'].values():api('/api/v1/admin/rankings/pool/'+v['id'],admin,{'duplicateGroup':v['slug'],'note':'Synthetic mobile layout fixture'},method='PUT')
    snapshot=api('/api/v1/admin/rankings/snapshots',admin,{'title':'隔离移动端合成榜单 '+stamp,'minimumSamples':3})
    board=api('/api/v1/rankings/suites/'+f['suite']['id'])
    assert board['entries'] and any(e['rank'] is not None for e in board['entries'])
    f['rankedFixture']={'snapshotId':snapshot['id'],'synthetic':True,'modelCalls':0}
    (WORK/'fixtures.json').write_text(json.dumps(f,ensure_ascii=False,indent=2),encoding='utf-8');return f

def pair_fixtures():
    f=fixtures()
    if f.get('pairVersion'):return f
    owner=f['author']['accessToken'];admin=f['admin']['accessToken']
    v=api('/api/v1/benchmarks',owner,{'spec':{'title':'移动预览交互专用合成基准','category':'FRONTEND','prompt':'隔离验收，没有真实模型调用。','output':{'kind':'STATIC_SITE','requiredFiles':['index.html']}}})
    api('/api/v1/versions/'+v['id']+'/request-review',owner,method='POST');v=api('/api/v1/admin/versions/'+v['id']+'/review',admin,{'approve':True})
    for n in [1,2]:
        content=('<!doctype html><html lang="zh"><meta name="viewport" content="width=device-width,initial-scale=1"><style>body{font:18px system-ui;margin:20px}button{padding:16px}</style><h1>隔离预览 '+str(n)+'</h1><button onclick="this.textContent=\'已点击\'">测试按钮</button></html>').encode()
        r=requests.post('http://127.0.0.1:18086/api/v1/assets',headers={'Authorization':'Bearer '+owner},data={'purpose':'SUBMISSION'},files={'file':('touch.html',content,'text/html')},timeout=20);assert r.status_code==201,r.text
        s=api('/api/v1/versions/'+v['id']+'/submissions',owner,{'manifestHash':v['manifestHash'],'assetId':r.json()['id'],'run':{'model':'隔离预览交互测试 '+str(n)}})
        api('/api/v1/submissions/'+s['id']+'/seal',owner,method='POST')
    f['pairVersion']=v;(WORK/'fixtures.json').write_text(json.dumps(f,ensure_ascii=False,indent=2),encoding='utf-8');return f

if __name__=='__main__':
    import sys
    f=ranked_fixtures() if '--ranked' in sys.argv else pair_fixtures() if '--pairs' in sys.argv else fixtures();print(json.dumps({'synthetic':True,'modelCalls':0,'domains':len(f['versions']),'ranked':bool(f.get('rankedFixture'))}))
