"""Production-image rehearsal only: isolated Compose project, real MySQL and reverse proxy.

Requires .runtime/deploy-audit-20260924/audit.env and the isolated override.
Never targets the user's business deployment or calls a model provider.
"""
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import subprocess
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import uuid
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/deploy-audit-20260924'
UI = 'http://localhost:18084'
PREVIEW = 'http://localhost:18085'
COMPOSE = ['docker','compose','--env-file',str(WORK/'audit.env'),'-f',str(ROOT/'compose.production.yml'),'-f',str(WORK/'compose.audit.yml'),'-p','obh-deploy-audit']


def main():
    config = dict(line.split('=',1) for line in (WORK/'audit.env').read_text().splitlines() if '=' in line)
    container = subprocess.check_output([*COMPOSE,'ps','-q','api'],text=True).strip()
    info = json.loads(subprocess.check_output(['docker','inspect',container],text=True))[0]
    assert info['Config']['Labels']['com.docker.compose.project'] == 'obh-deploy-audit'
    assert info['Config']['Image'] == 'openbenchhub-api:deploy-audit'
    spec = importlib.util.spec_from_file_location('deployment_fixture_api',ROOT/'frontend/tests/browser_review.py')
    base = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(base)
    base.API = UI
    api = base.api
    checks=[]
    for path in ['/rankings','/models','/models/00000000-0000-0000-0000-000000000000','/agent/authorize','/register']:
        with urlopen(UI+path) as response:
            content=response.read().decode()
            assert '<div id="app"></div>' in content
            assert '@vite/client' not in content
            assert response.headers['X-Content-Type-Options']=='nosniff'
    checks.append('Built SPA supports deep-link refresh without the Vite development server')
    for path in ['/internal/worker/jobs','/internal/preview/test','/actuator/health','/assets/no-such-file.js']:
        try:urlopen(UI+path)
        except HTTPError as e:assert e.code==404
        else:raise AssertionError('Expected 404 for '+path)
    checks.append('Public ingress rejects internal/actuator routes and missing static assets do not return the SPA')
    capabilities=api('/api/v1/catalog')['capabilities']
    assert not capabilities['codeExecution']['enabled'] and not capabilities['controlledModelRuns']['enabled']
    checks.append('Worker and paid-provider features are visibly disabled until configured')
    who=api('/api/v1/auth/register','POST',{'login':'deploy_'+uuid.uuid4().hex[:10],'displayName':'部署验收用户','password':'abcdef'})
    token=who['accessToken']
    updated=api('/api/v1/auth/profile','PUT',{'displayName':'中文显示名验收'},token)
    assert updated['displayName']=='中文显示名验收'
    admin=api('/api/v1/auth/login','POST',{'login':config['BOOTSTRAP_ADMIN_LOGIN'],'password':config['BOOTSTRAP_ADMIN_PASSWORD']})['accessToken']
    checks.append('Registration with six-character password and Chinese display-name update work through the production proxy')
    definition=json.loads((ROOT/'examples/benchmarks/frontend-static-planner.json').read_text(encoding='utf-8'))
    definition['slug']='deploy-audit-'+uuid.uuid4().hex[:8]
    definition['spec']['title']='部署验收演示 · 无真实模型调用'
    version=api('/api/v1/benchmarks','POST',definition,token)
    api('/api/v1/versions/'+version['id']+'/request-review','POST',token=token)
    version=api('/api/v1/admin/versions/'+version['id']+'/review','POST',{'approve':True,'note':'Isolated production packaging acceptance'},admin)
    for suffix,mime in [('', 'text/html'),('/agent.md','text/markdown'),('/benchmark.json','application/json'),('/result-template.json','application/json')]:
        with urlopen(version['fixedUrl']+suffix) as response:
            body=response.read().decode()
            assert response.headers['Content-Type'].startswith(mime), (suffix, response.headers['Content-Type'])
            assert '<div id="app"></div>' not in body
    assert api('/api/v1/agent/client')['apiBaseUrl']==UI
    with urlopen(UI+'/agent.md') as response:assert UI.encode() in response.read()
    with urlopen(UI+'/agent/client.zip') as response:assert response.read(2)==b'PK'
    checks.append('Fixed benchmark HTML/Markdown/manifest/result template and Agent CLI downloads route to the backend')
    asset=base.upload(token,'index.html',b'<!doctype html><html><body><h1>Isolated deployment preview</h1><script>document.body.dataset.scriptRan="yes"</script></body></html>')
    run={'model':'Synthetic deployment artifact','provider':'No provider call','harness':'Manual fixture','harnessVersion':'1','attempts':1,'humanEdited':True,'networkUsed':False,'durationSeconds':0,'totalTokens':0,'notes':'Synthetic routing acceptance only'}
    submission=api('/api/v1/versions/'+version['id']+'/submissions','POST',{'manifestHash':version['manifestHash'],'run':run,'assetId':asset['id']},token,{'Idempotency-Key':uuid.uuid4().hex})
    preview=PREVIEW+'/submissions/'+submission['id']+'/site/index.html'
    try:urlopen(preview)
    except HTTPError as e:assert e.code==404
    else:raise AssertionError('Draft preview leaked')
    api('/api/v1/submissions/'+submission['id']+'/seal','POST',token=token)
    with urlopen(preview) as response:
        policies=response.headers.get_all('Content-Security-Policy')
        assert any('sandbox allow-scripts' in x and 'connect-src \'none\'' in x for x in policies)
        assert any('frame-ancestors '+UI in x for x in policies)
        assert 'allow-same-origin' not in ''.join(policies)
        assert not response.headers.get('Set-Cookie')
        assert b'Isolated deployment preview' in response.read()
    checks.append('Separate preview origin rejects drafts and preserves both sandbox and frame-ancestor CSP headers')
    # Deterministic source addresses test Tomcat's exact proxy trust and Caddy's header overwrite.
    keys=[hashlib.sha256(('login-ip:'+ip).encode()).hexdigest() for ip in ['172.30.91.10','172.30.91.11','172.30.91.2','203.0.113.8']]
    sql='\n'.join("SELECT COALESCE(SUM(hits),0) FROM request_limits WHERE key_hash='"+key+"';" for key in keys)
    def counters():
        raw=subprocess.check_output([*COMPOSE,'exec','-T','mysql','sh','-c','MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" --batch --skip-column-names "$MYSQL_DATABASE"'],input=sql.encode())
        return list(map(int,raw.split()))
    before=counters()
    for suffix in [10,11]:
        subprocess.run(['docker','run','--rm','--network','obh-deploy-audit_ingress','--ip',f'172.30.91.{suffix}','nginx:1.28-alpine','wget','-qO-','--header=Host: localhost:8080','--header=X-Forwarded-For: 203.0.113.8','--header=Content-Type: application/json','--post-data={"login":"proxyprobe","password":"invalid"}','http://edge:8080/api/v1/auth/login'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    after=counters()
    assert [a-b for a,b in zip(after,before)]==[1,1,0,0],(before,after)
    checks.append('Two real client IPs get separate rate-limit counters; spoofed X-Forwarded-For and proxy IP are not trusted as client identities')
    errors=[]
    with sync_playwright() as p:
        browser=p.chromium.launch()
        page=browser.new_page(viewport={'width':1280,'height':960})
        page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto(UI+'/rankings')
        expect(page.locator('main')).to_contain_text('全站模型排行榜')
        page.goto(UI+'/submissions/'+submission['id'])
        expect(page.locator('iframe')).to_be_visible()
        expect(page.frame_locator('iframe').get_by_role('heading',name='Isolated deployment preview')).to_be_visible()
        page.goto(UI+'/b/'+version['slug']+'/v/'+version['number'])
        expect(page.locator('main')).to_contain_text('部署验收演示')
        assert not errors,errors
        browser.close()
    checks.append('Real Chromium renders the built leaderboard, benchmark deep link and sandboxed published artifact iframe')
    images={}
    for service in ['api','frontend']:
        service_container=subprocess.check_output([*COMPOSE,'ps','-q',service],text=True).strip()
        images[service]=subprocess.check_output(['docker','inspect',service_container,'--format','{{.Image}}'],text=True).strip()
    report={'passed':True,'synthetic':True,'realModelCalls':0,'project':'obh-deploy-audit','checks':checks,'browserErrors':errors,'tls':'Configuration validated; public certificate issuance deferred to actual DNS/server','runtimeImages':images}
    (WORK/'production-smoke.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False))


if __name__=='__main__':main()
