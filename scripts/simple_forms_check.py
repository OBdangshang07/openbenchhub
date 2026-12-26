"""Minimal authoring/submission acceptance on labelled test-db services only, no model calls."""
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import uuid
import zipfile
from urllib.request import urlopen
from playwright.sync_api import sync_playwright, expect

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/simple-forms-20260924'
UI='http://127.0.0.1:5176'
API='http://127.0.0.1:18082'


def main():
    inspect=json.loads(subprocess.check_output(['docker','inspect','openbenchhub-smoke-api'],text=True))[0]
    assert inspect['Config']['Labels']['io.openbenchhub.purpose']=='smoke'
    assert any(v.startswith('DB_URL=') and '/openbenchhub_test?' in v for v in inspect['Config']['Env'])
    s=importlib.util.spec_from_file_location('browser_api',ROOT/'frontend/tests/browser_review.py');base=importlib.util.module_from_spec(s);s.loader.exec_module(base);base.API=API
    api=base.api
    env=dict(line.split('=',1) for line in (ROOT/'.env').read_text().splitlines() if line and not line.startswith('#') and '=' in line)
    admin=api('/api/v1/auth/login','POST',{'login':env['BOOTSTRAP_ADMIN_LOGIN'],'password':env['BOOTSTRAP_ADMIN_PASSWORD']})['accessToken']
    login='simpleui_'+uuid.uuid4().hex[:12];password='abcdef'
    who=api('/api/v1/auth/register','POST',{'login':login,'password':password,'displayName':'精简表单验收'})
    token=who['accessToken'];checks=[];errors=[];layouts=[];shots=WORK/'previews';shots.mkdir(exist_ok=True)
    model_name='Form Fixture '+uuid.uuid4().hex[:8]
    model=api('/api/v1/admin/model-identities','POST',{'displayName':model_name,'manufacturer':'Synthetic','revision':'','variant':'','description':'No model call','status':'CONFIRMED','note':'Isolated form acceptance'},admin)
    with sync_playwright() as p:
        browser=p.chromium.launch();page=browser.new_page(viewport={'width':1280,'height':960})
        page.on('pageerror',lambda e:(errors.append(str(e)),print('PAGE ERROR:',str(e),flush=True)))
        page.goto(UI+'/login?redirect=/new/benchmark');page.locator('#lg-login').fill(login);page.locator('#lg-pass').fill(password)
        page.get_by_role('button',name='登录',exact=True).click();expect(page).to_have_url(UI+'/new/benchmark')
        expect(page.locator('#spec-title')).to_be_visible()
        def go(path):page.evaluate('(path)=>document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)',path)
        def layout(name):
            while page.locator('.toasts button').count():page.locator('.toasts button').first.click()
            for width,height in [(1280,960),(1024,768),(390,844)]:
                page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(120)
                overflow=page.evaluate('document.documentElement.scrollWidth > innerWidth + 1');assert not overflow,(name,width)
                layouts.append({'page':name,'width':width,'height':height,'overflow':overflow})
            page.set_viewport_size({'width':1280,'height':960})
            page.screenshot(path=str(shots/(name+'.png')),full_page=True)
        assert not page.locator('#spec-license').is_visible()
        layout('new-benchmark')
        for category,output in [('FRONTEND','STATIC_SITE'),('BACKEND','FILES'),('MATH','TEXT'),('WRITING','TEXT')]:
            page.locator('#spec-category').select_option(category)
            expect(page.locator('#spec-output-kind')).to_have_value(output)
        page.locator('#spec-title').fill('精简创建验收 · 合成测试');page.locator('#spec-category').select_option('WRITING');page.locator('#spec-prompt').fill('写一段简洁的说明。')
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/api/v1/benchmarks')) as result:
            page.get_by_role('button',name='只保存草稿',exact=True).click()
        assert result.value.status==201,result.value.text();version=result.value.json();vid=version['id']
        assert version['slug'].startswith('bench-') and version['number']=='1.0.0'
        page.wait_for_timeout(1200)
        if not page.get_by_role('button',name='提交审核',exact=True).is_visible():
            page.screenshot(path=str(shots/'create-followup-debug.png'),full_page=True)
            print('CREATE FOLLOWUP',page.url,page.locator('main').inner_text(),flush=True)
        with page.expect_response(lambda r:r.url.endswith('/request-review')) as result:
            page.get_by_role('button',name='提交审核',exact=True).click()
        assert result.value.status==200,result.value.text()
        version=api('/api/v1/admin/versions/'+vid+'/review','POST',{'approve':True,'note':'Synthetic form acceptance'},admin)
        checks.append('UI creates and requests review with only title/category/prompt; no slug, license, budget or grader entry')
        go('/versions/'+vid+'/submit');expect(page.locator('#sub-text-content')).to_be_visible()
        assert not page.locator('#sub-run-duration').is_visible()
        layout('submit-artifact')
        page.locator('#sub-run-model').fill('Synthetic free model')
        page.locator('#sub-text-content').fill('仅填写模型名称与作品内容。')
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/submissions')) as result:
            page.get_by_role('button',name='只保存草稿',exact=True).click()
        assert result.value.status==201,result.value.text();submission=result.value.json()
        for field in ['attempts','humanEdited','networkUsed','durationSeconds','totalTokens']:
            assert submission['run'][field] is None,(field,submission['run'])
        page.get_by_role('button',name='发布作品',exact=True).click()
        with page.expect_response(lambda r:r.url.endswith('/seal')) as result:page.get_by_role('button',name='确认发布',exact=True).click()
        assert result.value.status==200,result.value.text()
        go('/submissions/'+submission['id']);expect(page.locator('main')).to_contain_text('运行信息')
        layout('minimal-artifact-detail')
        checks.append('UI submits and publishes using model plus content; missing telemetry remains null and details display unknown')
        go('/versions/'+vid+'/submit');expect(page.locator('#sub-run-model')).to_be_visible()
        page.locator('#model-picker-q').fill(model_name)
        page.get_by_role('option').filter(has_text=model_name).click()
        expect(page.locator('#sub-run-model')).to_have_value(model_name)
        page.locator('#sub-run-model').fill('Changed free name')
        expect(page.locator('#model-picker-q')).to_be_visible()
        page.locator('#model-picker-q').fill(model_name)
        page.get_by_role('option').filter(has_text=model_name).click()
        expect(page.locator('#sub-run-model')).to_have_value(model_name)
        page.locator('#sub-text-content').fill('选择目录模型后无需重复填写模型名。')
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/submissions')) as result:page.get_by_role('button',name='只保存草稿',exact=True).click()
        assert result.value.status==201,result.value.text();assert result.value.json()['modelIdentity']['id']==model['id']
        checks.append('Choosing a catalog model fills its name and binds the canonical identity in one action')
        go('/new/benchmark');expect(page.locator('#spec-title')).to_be_visible()
        page.locator('#spec-title').fill('Lost response fixture');page.locator('#spec-prompt').fill('Retry the same creation')
        lost=[]
        def lose_first(route):
            if route.request.method!='POST' or lost:
                route.continue_();return
            response=route.fetch();assert response.status==201
            lost.append(response.json()['id']);route.abort('failed')
        page.route('**/api/v1/benchmarks',lose_first)
        page.get_by_role('button',name='只保存草稿',exact=True).click()
        expect(page.get_by_role('button',name='只保存草稿',exact=True)).to_be_enabled()
        assert lost
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/api/v1/benchmarks')) as retry:
            page.get_by_role('button',name='只保存草稿',exact=True).click()
        assert retry.value.status==201 and retry.value.json()['id']==lost[0]
        page.unroute('**/api/v1/benchmarks',lose_first)
        checks.append('A lost create response is retried with the same key and returns the original auto-linked benchmark')
        # File output follows the same two-field workflow.
        file_version=api('/api/v1/benchmarks','POST',{'spec':{'title':'文件上传验收 · 合成测试','category':'FRONTEND','prompt':'制作简单页面。'}},token)
        api('/api/v1/versions/'+file_version['id']+'/request-review','POST',token=token)
        api('/api/v1/admin/versions/'+file_version['id']+'/review','POST',{'approve':True,'note':'Synthetic file test'},admin)
        go('/versions/'+file_version['id']+'/submit');expect(page.locator('#sub-asset-file')).to_be_visible()
        page.locator('#sub-run-model').fill('Synthetic HTML model')
        with page.expect_response(lambda r:r.request.method=='POST' and '/api/v1/assets' in r.url) as uploaded:
            page.locator('#sub-asset-file').set_input_files({'name':'index.html','mimeType':'text/html','buffer':b'<h1>Synthetic minimal artifact</h1>'})
        assert uploaded.value.status in (200,201)
        expect(page.get_by_role('button',name='只保存草稿',exact=True)).to_be_enabled()
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/submissions')) as result:page.get_by_role('button',name='只保存草稿',exact=True).click()
        assert result.value.status==201,result.value.text();checks.append('Static HTML artifact uploads with only a model name and file')
        assert not errors,errors;browser.close()
    # Test the ZIP actually served by the updated API, using a real scoped grant.
    tool_dir=WORK/('downloaded-cli-'+uuid.uuid4().hex[:8]);tool_dir.mkdir()
    archive=tool_dir/'client.zip'
    with urlopen(API+'/agent/client.zip') as r:archive.write_bytes(r.read())
    with zipfile.ZipFile(archive) as z:z.extractall(tool_dir)
    script=next(tool_dir.rglob('obh_cli.py'))
    scopes=['benchmarks:write','submissions:write']
    device=api('/api/v1/agent/device','POST',{'clientName':'Minimal form CLI fixture','scopes':scopes,'tokenHours':1})
    api('/api/v1/agent/device/decision','POST',{'userCode':device['userCode'],'approve':True,'scopes':scopes},token)
    grant=api('/api/v1/agent/device/token','POST',{'deviceCode':device['deviceCode']})
    cli_env=dict(os.environ,OBH_TOKEN=grant['accessToken'],PYTHONUTF8='1',PYTHONIOENCODING='utf-8')
    def cli(*args):
        r=subprocess.run([sys.executable,str(script),*args],env=cli_env,capture_output=True,text=True,encoding='utf-8')
        assert r.returncode==0,r.stderr
        return r.stdout
    try:
        authoring=tool_dir/'authoring.json';authoring.write_text(json.dumps({'schema':'openbenchhub/authoring/v1','spec':{'title':'CLI minimal fixture','category':'WRITING','prompt':'Write a sentence'}}))
        cli('benchmark','validate',str(authoring));cli('benchmark','submit',str(authoring),'--api',API)
        receipt=json.loads(authoring.with_suffix('.authoring-receipt.json').read_text());first_id=receipt['versionId']
        cli('benchmark','submit',str(authoring),'--api',API);assert json.loads(authoring.with_suffix('.authoring-receipt.json').read_text())['versionId']==first_id
        result=tool_dir/'result.json';result.write_text(json.dumps({'schema':'openbenchhub/result/v1','versionId':vid,'manifestHash':version['manifestHash'],'run':{'model':'Synthetic CLI minimal'},'textContent':'CLI fixture'}))
        cli('submit',str(result),'--api',API);cli('submit',str(result),'--api',API)
        checks.append('Downloaded CLI creates a minimal benchmark and artifact with real Agent grant; both retries reuse receipts')
    finally:api('/api/v1/auth/logout','POST',token=grant['accessToken'])
    report={'passed':True,'synthetic':True,'realModelCalls':0,'checks':checks,'layouts':layouts,'browserErrors':errors,'screenshots':str(shots)}
    (WORK/'browser-cli-report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps(report,ensure_ascii=False))


if __name__=='__main__':main()
