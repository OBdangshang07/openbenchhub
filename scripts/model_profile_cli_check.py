"""Exercise the real CLI and Agent scopes against isolated, labelled UI fixtures."""
import json
import os
from pathlib import Path
import subprocess
import sys
import urllib.request
import uuid

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/model-profile-20260924'
API='http://127.0.0.1:18082'


def api(path,method='GET',body=None,token=None):
    headers={'Content-Type':'application/json'}
    if token: headers['Authorization']='Bearer '+token
    request=urllib.request.Request(API+path,method=method,headers=headers,data=None if body is None else json.dumps(body).encode())
    with urllib.request.urlopen(request,timeout=30) as response:
        raw=response.read()
        return json.loads(raw) if raw else None


def main():
    inspect=json.loads(subprocess.check_output(['docker','inspect','openbenchhub-smoke-api'],text=True))[0]
    assert inspect['Config']['Labels']['io.openbenchhub.purpose']=='smoke'
    assert any(x.startswith('DB_URL=') and '/openbenchhub_test?' in x for x in inspect['Config']['Env'])
    f=json.loads((WORK/'fixtures.json').read_text(encoding='utf-8'))
    user=f['accounts']['author']
    token=api('/api/v1/auth/login','POST',{'login':user['user']['login'],'password':user['password']})['accessToken']
    device=api('/api/v1/agent/device','POST',{'clientName':'Synthetic model CLI acceptance','scopes':['submissions:write','submissions:publish'],'tokenHours':1})
    api('/api/v1/agent/device/decision','POST',{'userCode':device['userCode'],'approve':True,'scopes':['submissions:write','submissions:publish']},token)
    grant=api('/api/v1/agent/device/token','POST',{'deviceCode':device['deviceCode']})
    environment=dict(os.environ,OBH_TOKEN=grant['accessToken'],PYTHONUTF8='1',PYTHONIOENCODING='utf-8')
    def cli(*args):
        result=subprocess.run([sys.executable,str(ROOT/'tools/obh-cli/obh_cli.py'),*args,'--api',API],env=environment,cwd=ROOT,text=True,capture_output=True,encoding='utf-8')
        assert result.returncode==0,result.stderr
        return json.loads(result.stdout)
    try:
        search=cli('models','search','Atlas')
        assert f['atlas']['id'] in [x['id'] for x in search['items']]
        name='演示模型Atlas4.1Flash'
        resolution=cli('models','resolve',name,'--provider','演示 API 来源')
        assert resolution['status']=='RESOLVED' and resolution['model']['id']==f['atlas']['id']
        query='/api/v1/model-identities/resolve?name=unregistered-cli-fixture&provider=test'
        assert api(query,token=grant['accessToken'])['status']=='UNKNOWN'
        version=f['versions'][0]
        result={'schema':'openbenchhub/result/v1','versionId':version['id'],'manifestHash':version['manifestHash'],'modelIdentityId':f['atlas']['id'],'run':{'model':name,'provider':'演示 API 来源','harness':'CLI 验收 Agent','harnessVersion':'1.0','attempts':1,'humanEdited':False,'networkUsed':False,'durationSeconds':5,'totalTokens':20,'notes':'Synthetic CLI acceptance; no model called'},'textContent':'Synthetic CLI draft; never real model evidence.'}
        path=WORK/('cli-result-'+uuid.uuid4().hex+'.json')
        path.write_text(json.dumps(result,ensure_ascii=False),encoding='utf-8')
        submitted=cli('submit',str(path))
        repeated=cli('submit',str(path))
        assert submitted['submissionId']==repeated['submissionId']
        assert submitted['modelIdentity']['id']==f['atlas']['id'] and submitted['status']=='DRAFT'
        conflict=cli('models','resolve',f['nova']['displayName'],'--model-id',f['atlas']['id'])
        assert conflict['status']=='CONFLICT'
        report={'checks':['Public search','Exact normalized resolution','Agent grant lookup scope','Explicit canonical ID submission','Idempotent retry','Mismatched ID conflict'],'passed':True,'synthetic':True,'modelCalls':0}
        (WORK/'cli-live-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
        print(json.dumps(report,ensure_ascii=False))
    finally:
        api('/api/v1/auth/logout','POST',token=grant['accessToken'])


if __name__=='__main__':main()
