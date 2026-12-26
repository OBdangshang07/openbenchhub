"""Real Chromium user journeys against the isolated MySQL stack; no production writes."""
import json
from pathlib import Path
import subprocess
import uuid
from playwright.sync_api import sync_playwright, expect
from community_comparison_check import api

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/usability-20260925'
UI='http://localhost:5186'

def main():
    container=json.loads(subprocess.check_output(['docker','inspect','obh-usability-api'],text=True))[0]
    assert any(v.startswith('TEST_DB_URL=') and '/openbenchhub_test?' in v for v in container['Config']['Env'])
    admin=api('/api/v1/auth/login',body={'login':'admin_content_check','password':'synthetic-admin-check-only'})['accessToken']
    suffix=uuid.uuid4().hex[:10];login='usability_'+suffix;password='abcdef'
    title='上手流程验收 '+suffix;prompt='写一段说明。仅为隔离测试，不是真实模型结果。'
    checks=[];layouts=[];errors=[];shots=WORK/'previews';shots.mkdir(parents=True,exist_ok=True)
    with sync_playwright() as p:
        browser=p.chromium.launch();page=browser.new_page(viewport={'width':1280,'height':960})
        page.set_default_timeout(10000)
        page.on('dialog',lambda d:print('DIALOG',d.type,d.message,flush=True))
        page.on('pageerror',lambda e:errors.append(str(e)))
        def go(path):
            print('NAVIGATE',path,flush=True)
            page.evaluate('(path)=>{void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)}',path)
            expect(page).to_have_url(UI+path)
        def layout(name):
            print('CHECK',name,flush=True)
            for width,height in [(1280,960),(1024,768),(390,844)]:
                print('VIEWPORT',name,width,flush=True)
                page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(130)
                assert not page.evaluate('document.documentElement.scrollWidth>innerWidth+1'),(name,width)
                layouts.append({'page':name,'width':width,'height':height,'overflow':False})
            page.set_viewport_size({'width':1280,'height':960})
            while page.locator('.toasts button').count():page.locator('.toasts button').first.click()
            page.screenshot(path=str(shots/(name+'.png')),full_page=True,timeout=10000)
        def fill_benchmark(name):
            expect(page.locator('#spec-title')).to_be_visible()
            page.locator('#spec-title').fill(name);page.locator('#spec-category').select_option('WRITING');page.locator('#spec-prompt').fill(prompt)
        def fill_submission(text):
            expect(page.locator('#sub-text-content')).to_be_visible()
            page.locator('#sub-text-content').fill(text);page.locator('#sub-run-model').fill('合成测试模型 '+suffix)
        page.goto(UI+'/new/benchmark')
        expect(page.locator('#lg-login')).to_be_visible()
        page.get_by_role('link',name='注册账号',exact=True).click()
        page.locator('#rg-login').fill(login);page.locator('#rg-name').fill('新用户验收');page.locator('#rg-pass').fill(password);page.locator('#rg-confirm').fill(password)
        page.get_by_role('button',name='注册账号',exact=True).click()
        expect(page).to_have_url(UI+'/new/benchmark')
        owner=api('/api/v1/auth/login',body={'login':login,'password':password})['accessToken']
        fill_benchmark(title);layout('create-benchmark')
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/api/v1/benchmarks')) as response:
            page.get_by_role('button',name='创建并提交审核',exact=True).click()
        version=response.value.json();vid=version['id']
        expect(page).to_have_url(UI+'/me/versions')
        expect(page.locator('main')).to_contain_text(title)
        expect(page.locator('main')).to_contain_text('等待管理员审核，无需重复提交')
        assert api('/api/v1/versions/'+vid,owner)['status']=='IN_REVIEW'
        checks.append('Guest registration returns to intended create page; three basic fields create a single benchmark and send it for review')
        published=api('/api/v1/admin/versions/'+vid+'/review',admin,{'approve':True})
        go('/explore');expect(page).to_have_url(UI+'/explore');go('/me/versions')
        expect(page.get_by_role('button',name='创建新版本',exact=True)).to_be_visible()
        page.get_by_role('button',name='创建新版本',exact=True).click()
        expect(page.locator('#spec-title')).to_have_value(title)
        expect(page.locator('#spec-prompt')).to_have_value(prompt)
        expect(page.locator('#create-number')).to_have_value('1.0.1')
        # Returning to ordinary creation must not reuse a derived version's form.
        go('/new/benchmark')
        expect(page.locator('#spec-title')).to_have_value('')
        expect(page.locator('#create-number')).to_have_value('1.0.0')
        go('/new/benchmark?derive='+version['slug']+'&from='+vid)
        expect(page.locator('#spec-title')).to_have_value(title)
        expect(page.locator('#create-number')).to_have_value('1.0.1')
        page.locator('#spec-title').fill(title+' 修订')
        with page.expect_response(lambda r:r.request.method=='POST' and '/benchmarks/' in r.url and r.url.endswith('/versions')) as response:
            page.get_by_role('button',name='只保存草稿',exact=True).click()
        derived=response.value.json()
        expect(page).to_have_url(UI+'/versions/'+derived['id']+'/edit')
        assert derived['status']=='DRAFT' and derived['spec']['prompt']==prompt and derived['number']=='1.0.1'
        assert api('/api/v1/versions/'+vid)['manifestHash']==published['manifestHash']
        checks.append('New version carries original content and next free version number; draft stays private and original published manifest stays unchanged')
        # Server saves and accepts review, but its response is lost: never recreate.
        go('/new/benchmark');fill_benchmark(title+' 丢失响应')
        def drop_review(route):
            route.fetch();route.abort()
        page.route('**/request-review',drop_review)
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/api/v1/benchmarks')) as response:
            page.get_by_role('button',name='创建并提交审核',exact=True).click()
        recovery=response.value.json()
        expect(page).to_have_url(UI+'/versions/'+recovery['id']+'/edit')
        page.unroute('**/request-review',drop_review)
        expect(page.locator('main')).to_contain_text('审核中')
        assert api('/api/v1/versions/'+recovery['id'],owner)['status']=='IN_REVIEW'
        records=api('/api/v1/me/versions?size=100',owner)['items']
        assert len([v for v in records if v['spec']['title']==title+' 丢失响应'])==1
        checks.append('Review response loss opens the saved version with actual review status, without creating a duplicate benchmark')
        # Explicitly selecting automatic grading still requires its real answer config.
        go('/new/benchmark');fill_benchmark(title+' 自动判题')
        page.locator('#spec-category').select_option('MATH')
        page.locator('#spec-eval-mode').evaluate('(el)=>el.closest("details").open=true')
        page.locator('#spec-eval-mode').select_option('NUMERIC_EXACT')
        expect(page.get_by_role('button',name='保存并配置判题',exact=True)).to_be_visible()
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/api/v1/benchmarks')) as response:
            page.get_by_role('button',name='保存并配置判题',exact=True).click()
        automatic=response.value.json()
        assert response.value.status==201,automatic
        expect(page).to_have_url(UI+'/versions/'+automatic['id']+'/edit')
        assert api('/api/v1/versions/'+automatic['id'],owner)['status']=='DRAFT'
        checks.append('Automatic grading guides authors to configure answers instead of falsely claiming review is ready')
        go('/versions/'+vid+'/submit');fill_submission('直接发布的合成测试作品。')
        layout('submit-work')
        page.get_by_role('button',name='发布作品',exact=True).click()
        page.get_by_role('dialog').get_by_role('button',name='取消',exact=True).click()
        assert api('/api/v1/me/submissions?size=100',owner)['totalElements']==0
        page.get_by_role('button',name='发布作品',exact=True).click()
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/submissions')) as response:
            page.get_by_role('button',name='确认发布',exact=True).click()
        first=response.value.json()
        expect(page.locator('main')).to_contain_text('作品已公开发布')
        sealed=api('/api/v1/submissions/'+first['id'])
        assert sealed['status']=='SEALED'
        assert all(sealed['run'][field] is None for field in ['attempts','humanEdited','networkUsed','durationSeconds','totalTokens'])
        layout('published-work')
        checks.append('Publish is explicit and cancellable, then saves and publishes in one flow; optional unknown run facts remain null')
        # Partial failure after draft creation: retry only publishes the saved id.
        page.get_by_role('button',name='再提交一份',exact=True).click();fill_submission('发布失败后恢复的合成测试作品。')
        def fail_seal(route):route.fulfill(status=503,content_type='application/json',body=json.dumps({'code':'TEST_OUTAGE','message':'隔离验收：临时发布故障'}))
        page.route('**/seal',fail_seal)
        page.get_by_role('button',name='发布作品',exact=True).click()
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/submissions')) as response:
            page.get_by_role('button',name='确认发布',exact=True).click()
        retry=response.value.json()
        expect(page.locator('main')).to_contain_text('草稿已保存，尚未公开')
        expect(page.get_by_role('dialog')).to_have_count(0)
        assert api('/api/v1/submissions/'+retry['id'],owner)['status']=='DRAFT'
        page.unroute('**/seal',fail_seal)
        page.get_by_role('button',name='发布作品',exact=True).click();page.get_by_role('button',name='确认发布',exact=True).click()
        expect(page.locator('main')).to_contain_text('作品已公开发布')
        assert api('/api/v1/me/submissions?size=100',owner)['totalElements']==2
        assert api('/api/v1/submissions/'+retry['id'])['status']=='SEALED'
        checks.append('Publishing failure keeps the saved draft; retry publishes the same record without duplicate submissions')
        page.get_by_role('button',name='再提交一份',exact=True).click();fill_submission('暂不公开的合成草稿。')
        page.get_by_role('button',name='只保存草稿',exact=True).click()
        expect(page.locator('main')).to_contain_text('草稿已保存，尚未公开')
        page.get_by_role('button',name='我的作品',exact=True).click()
        expect(page.locator('main')).to_contain_text('尚未公开，发布后才会出现在作品列表')
        expect(page.locator('main')).not_to_contain_text('HUMAN_EVALUATION_AVAILABLE')
        layout('my-works')
        checks.append('Save-only remains private; personal works show readable states and the next action')
        go('/versions/'+vid+'/pairs')
        expect(page.get_by_role('button',name='左侧更好',exact=True)).to_be_visible()
        votes=[];page.on('request',lambda r:votes.append(r.url) if r.method=='POST' and r.url.endswith('/vote') else None)
        page.locator('h1').click()
        for key in ['ArrowLeft','ArrowRight','ArrowDown','Escape','s']:page.keyboard.press(key)
        page.wait_for_timeout(150);assert not votes
        layout('comparison')
        page.get_by_role('button',name='左侧更好',exact=True).click()
        expect(page.get_by_role('button',name='再抽一对',exact=True)).to_be_visible()
        assert len(votes)==1
        checks.append('Normal arrow/Escape/S keys never cast votes by default; explicit uploader vote succeeds exactly once')
        # Only this owner's isolated published test is withdrawn.
        api('/api/v1/admin/versions/'+vid+'/withdraw',admin,{'note':'隔离验收：检查下架状态的用户提示'})
        go('/me/versions');expect(page.locator('main')).to_contain_text('已停止公开，可查看下架说明')
        expect(page.locator('main')).not_to_contain_text('静候审核')
        layout('my-benchmarks')
        go('/explore?q=missing-'+suffix)
        expect(page.get_by_role('link',name='清除全部筛选',exact=True)).to_be_visible()
        page.get_by_role('link',name='清除全部筛选',exact=True).click()
        expect(page).to_have_url(UI+'/explore')
        expect(page.get_by_role('link',name='第一次使用：怎样完成测试',exact=True)).to_be_visible()
        layout('explore')
        go('/me')
        expect(page.locator('main')).to_contain_text('常用功能')
        assert page.get_by_text('常用功能',exact=True).bounding_box()['y'] < page.get_by_role('heading',name='修改密码',exact=True).bounding_box()['y']
        checks.append('Withdrawn versions explain real status; empty searches offer reset and personal center prioritizes useful work before account settings')
        browser.close()
    assert not errors,errors
    report={'passed':True,'checks':checks,'layouts':layouts,'pageErrors':errors,'syntheticDataLocation':'openbenchhub_test only','productionMutations':False,'realModelCalls':0}
    (WORK/'browser-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False,indent=2))

if __name__=='__main__':main()
