"""Apply the reviewed identity migration to this project's local API; retain preview receipts."""
import json
from pathlib import Path
import urllib.request

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/model-profile-20260924'
API='http://127.0.0.1:18080'


def request(path,method='GET',body=None,token=None):
    headers={'Content-Type':'application/json'}
    if token:headers['Authorization']='Bearer '+token
    with urllib.request.urlopen(urllib.request.Request(API+path,method=method,headers=headers,data=None if body is None else json.dumps(body).encode()),timeout=30) as response:
        raw=response.read()
        return json.loads(raw) if raw else None


if __name__=='__main__':
    config=dict(line.split('=',1) for line in (ROOT/'.env').read_text(encoding='utf-8').splitlines() if line and not line.startswith('#') and '=' in line)
    session=request('/api/v1/auth/login','POST',{'login':config['BOOTSTRAP_ADMIN_LOGIN'],'password':config['BOOTSTRAP_ADMIN_PASSWORD']})
    token=session['accessToken']
    try:
        preview=request('/api/v1/admin/model-identities/backfill',token=token)
        (WORK/'business-backfill-preview.json').write_text(json.dumps(preview,ensure_ascii=False,indent=2),encoding='utf-8')
        before=[preview['remainingSubmissions'],preview['remainingCatalog']]
        for _ in range(100):
            if preview['remainingSubmissions']==0 and preview['remainingCatalog']==0:break
            preview=request('/api/v1/admin/model-identities/backfill','POST',{'limit':100,'note':'Initial approved model-identity migration. Preserve sealed declarations; unknown community models remain pending.'},token)
        else:raise RuntimeError('Backfill exceeded bounded batch limit')
        (WORK/'business-backfill-result.json').write_text(json.dumps(preview,ensure_ascii=False,indent=2),encoding='utf-8')
        print(json.dumps({'backfilledSubmissions':before[0],'backfilledCatalogEntries':before[1],'remainingSubmissions':preview['remainingSubmissions'],'remainingCatalog':preview['remainingCatalog'],'communityIdentityNotAutoVerified':True}))
    finally:request('/api/v1/auth/logout','POST',token=token)
