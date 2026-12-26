"""Account/model acceptance and screenshot fixtures on the isolated MySQL smoke API only.

All example scores are explicitly synthetic administrator rubric inputs, not model runs.
Do not run concurrently with Maven verification.
"""
from datetime import datetime, timezone
import importlib.util
import json
import os
import secrets
from pathlib import Path
import subprocess
import sys
import urllib.parse
import uuid

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/model-profile-20260924'
WORK.mkdir(parents=True, exist_ok=True)
spec = importlib.util.spec_from_file_location('browser_fixture', ROOT / 'frontend/tests/browser_review.py')
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)


def main():
    info = json.loads(subprocess.check_output(['docker', 'inspect', 'openbenchhub-smoke-api'], text=True))[0]
    environment = dict(item.split('=', 1) for item in info['Config']['Env'] if '=' in item)
    assert environment['DB_URL'].split('?', 1)[0].endswith('/openbenchhub_test')
    assert info['Config']['Labels']['io.openbenchhub.purpose'] == 'smoke'
    account_file = WORK / 'accounts.json'
    config = dict(line.split('=',1) for line in (ROOT/'.env').read_text(encoding='utf-8').splitlines() if line and not line.startswith('#') and '=' in line)
    if account_file.exists():
        f=json.loads(account_file.read_text(encoding='utf-8'))
        for who in f:
            old=f[who]
            f[who]={**base.api('/api/v1/auth/login','POST',{'login':old['user']['login'],'password':old['password']}),'password':old['password']}
    else:
        password=config['BOOTSTRAP_ADMIN_PASSWORD']
        f={'admin':{**base.api('/api/v1/auth/login','POST',{'login':config['BOOTSTRAP_ADMIN_LOGIN'],'password':password}),'password':password}}
        for role,label in [('author','测评作者'),('reviewer','社区评审'),('other','基准贡献者')]:
            password=secrets.token_hex(12)
            f[role]={**base.api('/api/v1/auth/register','POST',{'login':'model_ui_'+uuid.uuid4().hex[:12],'password':password,'displayName':label}),'password':password}
    account_file.write_text(json.dumps(f,ensure_ascii=False,indent=2),encoding='utf-8')
    admin = f['admin']['accessToken']
    users = [f[x]['accessToken'] for x in ('author', 'reviewer', 'other')]
    api = base.api
    saved = WORK / 'fixtures.json'
    if saved.exists():
        data = json.loads(saved.read_text(encoding='utf-8'))
        data['accounts'] = f
        saved.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding='utf-8')
        return
    run = uuid.uuid4().hex[:8]
    for entry in api('/api/v1/admin/rankings/pool', token=admin):
        api('/api/v1/admin/rankings/pool/' + entry['versionId'], 'DELETE', token=admin)
    def model(name):
        return api('/api/v1/admin/model-identities', 'POST', {'displayName':name, 'manufacturer':'演示厂商 · 合成数据', 'revision':'4.1', 'variant':'Flash', 'description':'这是隔离测试环境中的演示模型，分数仅用于检验页面与统计规则，不代表真实模型能力。', 'sourceUrl':None, 'note':'Synthetic UI acceptance fixture'}, admin)
    atlas = model('演示模型 Atlas-4.1-Flash')
    nova = model('演示模型 Nova 2 Pro')
    empty = model('演示模型 · 尚无成绩')
    versions, submissions, checks = [], [], []
    labels = ['前端交互与视觉表达', '后端接口设计', '数学推理', '算法正确性', '研究证据分析', '写作与结构表达']
    scores = [79, 74, 88, 82, 69, 77]
    for category, label, score in zip(['FRONTEND','BACKEND','MATH','ALGORITHM','RESEARCH','WRITING'], labels, scores):
        spec = {'title':label + ' · 演示基准', 'summary':'隔离环境合成数据，仅用于功能和截图验收。', 'category':category, 'kind':'HOSTED', 'prompt':'此任务仅为界面验收演示，不要求调用模型。提交合成文本并使用管理员评分校验统计。', 'license':'CC0-1.0', 'attribution':'OpenBenchHub synthetic UI acceptance', 'tags':['synthetic-model-profile-fixture'], 'resourceIds':[], 'output':{'kind':'TEXT','requiredFiles':[]}, 'permissions':{'network':False,'browser':False,'shell':False,'networkAllowList':[]}, 'limits':{'maxSeconds':3600,'maxAttempts':1,'maxTokens':10000}, 'evaluation':{'mode':'HUMAN_RUBRIC','instructions':'合成评分仅用于检验统计和页面，不代表真实测评。','criteria':[{'id':'quality','label':'演示评分','description':'Synthetic fixture score','weight':100}]}}
        version = api('/api/v1/benchmarks','POST',{'slug':f'model-profile-{run}-{category.lower()}','number':'1.0.0','spec':spec},users[0])
        api('/api/v1/versions/'+version['id']+'/request-review','POST',token=users[0])
        version = api('/api/v1/admin/versions/'+version['id']+'/review','POST',{'approve':True,'note':'Synthetic isolated browser acceptance'},admin)
        versions.append(version)
        api('/api/v1/admin/rankings/pool/'+version['id'],'PUT',{'duplicateGroup':f'profile-{run}-{category.lower()}','note':'Synthetic isolated screenshot pool'},admin)
        names = ['演示模型 Atlas-4.1-Flash','演示模型 Atlas 4.1 Flash','演示模型Atlas4.1Flash']
        for index, token in enumerate(users):
            config = {'model':names[index], 'provider':'演示 API 来源', 'harness':'示例 Agent', 'harnessVersion':'1.0', 'attempts':1,'humanEdited':False,'networkUsed':False,'durationSeconds':15,'totalTokens':400,'notes':'Synthetic fixture. No model called.'}
            def submit(name, grade):
                body = {'manifestHash':version['manifestHash'],'run':dict(config,model=name),'textContent':'## 演示作品\n\n本内容用于界面与统计功能验收，不是真实模型测试结果。'}
                item = api('/api/v1/versions/'+version['id']+'/submissions','POST',body,token,{'Idempotency-Key':'profile-'+uuid.uuid4().hex})
                item = api('/api/v1/submissions/'+item['id']+'/seal','POST',token=token)
                api('/api/v1/admin/submissions/'+item['id']+'/rubric-reviews','POST',{'status':'COMPLETED','ratings':{'quality':{'score':grade,'evidence':'Synthetic score for UI acceptance only.'}},'note':'合成演示数据，不代表真实模型表现'},admin)
                submissions.append(item)
            submit(names[index],score)
            if len(versions)<=3:
                submit(nova['displayName'],score-8)
        board=api('/api/v1/rankings/versions/'+version['id'])
        row=next(r for r in board['entries'] if r['identity']['modelIdentityId']==atlas['id'])
        assert row['parts'][0]['samples']==3 and row['score']==score
    checks.append('Three spelling variants resolve to one identity and one group with three contributors')
    suite=api('/api/v1/suites','POST',{'slug':'model-profile-suite-'+run,'number':'1.0.0','title':'六领域能力测评 · 演示基准集','members':[{'versionId':v['id'],'weight':1} for v in versions],'minimumRuns':3},users[0])
    api('/api/v1/suites/'+suite['id']+'/request-review','POST',token=users[0])
    suite=api('/api/v1/admin/suites/'+suite['id']+'/review','POST',{'approve':True,'note':'Synthetic screenshot acceptance'},admin)
    snapshot=api('/api/v1/admin/rankings/snapshots','POST',{'title':'六维榜单演示 · 合成数据，非真实测评','minimumSamples':3},admin)
    profile=api('/api/v1/model-identities/'+atlas['id']+'/profile')
    row=profile['board']['entries'][0]
    assert abs(row['score']-sum(scores)/6)<1e-8
    assert len(row['domains'])==6 and all(x['score'] is not None for x in row['domains'])
    candidate=api('/api/v1/model-identities/'+nova['id']+'/profile')['board']['entries'][0]
    assert candidate['score'] is None and candidate['coverage']==0.5
    checks.append('Snapshot panel has six real API axes; partial coverage stays null rather than zero')
    data={'createdAt':datetime.now(timezone.utc).isoformat(),'synthetic':True,'modelCalls':0,'accounts':f,'atlas':atlas,'nova':nova,'empty':empty,'versions':versions,'submissions':submissions,'suite':suite,'snapshot':snapshot,'configuration':row['identity']['key'],'checks':checks}
    saved.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps({'fixtures':str(saved),'checks':checks,'synthetic':True},ensure_ascii=False))


if __name__=='__main__':
    main()
