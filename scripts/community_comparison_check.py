"""Browser/API acceptance using only the explicitly isolated community-check stack."""
import io
import os
import json
from pathlib import Path
import subprocess
import uuid
import zipfile
import requests
from playwright.sync_api import sync_playwright, expect

ROOT=Path(__file__).resolve().parent.parent
WORK=Path(os.environ.get('OBH_CHECK_WORK',str(ROOT/'.runtime/community-comparison-20260925')))
API='http://localhost:18086'
UI='http://localhost:5186'

def api(path,token=None,body=None,method=None):
    headers={'Authorization':'Bearer '+token} if token else {}
    if body is not None: headers['Idempotency-Key']='comparison-check-'+uuid.uuid4().hex
    response=requests.request(method or ('POST' if body is not None else 'GET'),API+path,json=body,
        headers=headers,timeout=20)
    assert response.status_code<300,(path,response.status_code,response.text)
    return response.json() if response.content else None

def main():
    container=json.loads(subprocess.check_output(['docker','inspect',os.environ.get('OBH_CHECK_CONTAINER','obh-community-check-api')],text=True))[0]
    assert any(v.startswith('TEST_DB_URL=') and '/openbenchhub_test?' in v for v in container['Config']['Env'])
    assert '--spring.config.additional-location=file:/workspace/src/test/resources/application-test.yml' in container['Config']['Cmd']
    admin=api('/api/v1/auth/login',body={'login':os.environ.get('OBH_CHECK_ADMIN_LOGIN','community_check_admin'),'password':os.environ.get('OBH_CHECK_ADMIN_PASSWORD','synthetic-check-only')})['accessToken']
    stamp=uuid.uuid4().hex[:12]
    owner_login='compare_owner_'+stamp;voter_login='compare_voter_'+stamp;password='abcdef'
    owner=api('/api/v1/auth/register',body={'login':owner_login,'password':password})['accessToken']
    voter=api('/api/v1/auth/register',body={'login':voter_login,'password':password})['accessToken']
    version=api('/api/v1/benchmarks',admin,{'spec':{'title':'社区匿名对比 · 隔离演示','category':'FRONTEND','prompt':'制作一张清晰的说明卡片。仅用于功能测试，没有调用真实模型。'}})
    vid=version['id'];base='/api/v1/versions/'+vid
    api(base+'/request-review',admin,method='POST')
    version=api('/api/v1/admin/versions/'+vid+'/review',admin,{'approve':True})
    models=[];submissions=[]
    for n in range(2):
        model='Synthetic model '+stamp+' '+str(n);models.append(model)
        content=('<!doctype html><html lang="zh"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">'
            '<style>body{font:18px system-ui;background:#f5f1e7;color:#342f29;padding:24px}h1{font-size:30px}article{border:1px solid #ad9d87;padding:24px;border-radius:8px}</style>'
            '<article><h1>清晰地表达想法</h1><p>隔离演示作品 '+str(n+1)+'</p><p>这是一份用于测试匿名投票的合成页面，没有真实模型评分。</p><button onclick="this.textContent=\'已体验交互\'">体验交互</button></article></html>').encode()
        output=io.BytesIO()
        with zipfile.ZipFile(output,'w') as package:package.writestr('index.html',content)
        upload=requests.post(API+'/api/v1/assets',headers={'Authorization':'Bearer '+owner},data={'purpose':'SUBMISSION'},files={'file':('synthetic-comparison.zip',output.getvalue(),'application/zip')},timeout=20)
        assert upload.status_code==201,upload.text
        submission=api(base+'/submissions',owner,{'manifestHash':version['manifestHash'],'run':{'model':model},'assetId':upload.json()['id']})
        submissions.append(api('/api/v1/submissions/'+submission['id']+'/seal',owner,method='POST'))
    assert api(base+'/comparison-status')['code']=='LOGIN_REQUIRED'
    assert api(base+'/comparison-status',owner)['code']=='READY'
    checks=[];layouts=[];errors=[];shots=WORK/'previews';shots.mkdir(parents=True,exist_ok=True)
    with sync_playwright() as p:
        browser=p.chromium.launch()
        page=browser.new_page(viewport={'width':1280,'height':960})
        page.on('pageerror',lambda e:errors.append(str(e)))
        def layout(name):
            for width,height in [(1280,960),(1024,768),(390,844)]:
                page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(150)
                overflow=page.evaluate('document.documentElement.scrollWidth>innerWidth+1')
                assert not overflow,(name,width)
                layouts.append({'page':name,'width':width,'height':height,'overflow':False})
            page.set_viewport_size({'width':1280,'height':960})
            page.screenshot(path=str(shots/(name+'.png')),full_page=True)
        def go(path):page.evaluate('(path)=>document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)',path)
        detail='/b/'+version['slug']
        page.goto(UI+detail)
        page.locator('.folio-tabs').get_by_role('button',name='匿名对比',exact=True).click()
        button=page.get_by_role('button',name='登录后参与 →',exact=True);expect(button).to_be_enabled()
        expect(page.locator('main')).not_to_contain_text('DESCRIPTIVE_COMMUNITY_COUNTS_ONLY')
        layout('guest-entry')
        button.click();expect(page.locator('#lg-login')).to_be_visible()
        page.locator('#lg-login').fill(voter_login);page.locator('#lg-pass').fill(password)
        page.get_by_role('button',name='登录',exact=True).click()
        expect(page.locator('.pair-grid')).to_be_visible()
        expect(page.locator('.notice')).to_contain_text('不计入模型排行榜')
        for model in models:expect(page.locator('main')).not_to_contain_text(model)
        assert page.locator('.pair-grid iframe').count()==2
        for n in range(2):
            frame=page.locator('.pair-grid iframe').nth(n).content_frame
            expect(frame.locator('body')).to_contain_text('隔离演示作品')
            frame.get_by_role('button',name='体验交互').click()
            expect(frame.get_by_role('button',name='已体验交互')).to_be_visible()
        layout('anonymous-pair')
        checks.append('Guest entry on HUMAN_RUBRIC redirects through login into two interactive anonymous HTML previews from one uploader with minimal declarations')
        page.get_by_role('button',name='左侧更好',exact=False).click()
        expect(page.locator('.reveal')).to_have_count(2)
        expect(page.get_by_role('button',name='再抽一对',exact=True)).to_be_visible()
        assert api(base+'/statistics')['completedVotes']==1
        assert api('/api/v1/rankings/versions/'+vid)['entries']==[]
        page.get_by_role('button',name='再抽一对',exact=True).click()
        expect(page.locator('main')).to_contain_text('当前组合已投完')
        layout('all-pairs-voted')
        checks.append('Vote reveals both artifacts, increments community counts, leaves model ranking empty and explains exhausted pairs')
        go(detail);page.locator('.folio-tabs').get_by_role('button',name='匿名对比',exact=True).click()
        expect(page.get_by_role('button',name='开始匿名对比 →')).to_be_disabled()
        expect(page.locator('main')).to_contain_text('你已投完当前可参与的组合')
        page.goto(UI+'/login?redirect='+detail)
        page.locator('#lg-login').fill(owner_login);page.locator('#lg-pass').fill(password)
        page.get_by_role('button',name='登录',exact=True).click()
        page.locator('.cert-actions').get_by_role('button',name='匿名对比',exact=True).click()
        expect(page.locator('main')).to_contain_text('上传者也可参与')
        expect(page.get_by_role('button',name='开始匿名对比 →')).to_be_enabled()
        layout('uploader-entry')
        page.get_by_role('button',name='开始匿名对比 →').click()
        expect(page.locator('.pair-grid')).to_be_visible()
        expect(page.locator('.notice')).to_contain_text('不计入模型排行榜')
        page.get_by_role('button',name='左侧更好',exact=False).click()
        expect(page.get_by_role('button',name='再抽一对',exact=True)).to_be_visible()
        assert api(base+'/statistics')['completedVotes']==2
        assert api('/api/v1/rankings/versions/'+vid)['entries']==[]
        page.get_by_role('button',name='再抽一对',exact=True).click()
        expect(page.locator('main')).to_contain_text('当前组合已投完')
        checks.append('Uploader casts one community preference vote and cannot receive the same completed pair again; ranking remains unchanged')
        browser.close()
    assert not errors,errors
    report={'passed':True,'checks':checks,'layouts':layouts,'pageErrors':errors,'versionId':vid,'slug':version['slug'],'realModelCalls':0,'syntheticDataLocation':'isolated openbenchhub_test only'}
    (WORK/'browser-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False,indent=2))

if __name__=='__main__':main()
