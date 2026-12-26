"""Real browser acceptance for the isolated MySQL admin-content test stack only."""
import json
from pathlib import Path
import subprocess
import uuid
from playwright.sync_api import sync_playwright,expect
from community_comparison_check import api

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/admin-content-20260925'
UI='http://localhost:5186'

def main():
    container=json.loads(subprocess.check_output(['docker','inspect','obh-admin-check-api'],text=True))[0]
    assert any(v.startswith('TEST_DB_URL=') and '/openbenchhub_test?' in v for v in container['Config']['Env'])
    admin=api('/api/v1/auth/login',body={'login':'admin_content_check','password':'synthetic-admin-check-only'})['accessToken']
    stamp=uuid.uuid4().hex[:10]
    owner=api('/api/v1/auth/register',body={'login':'moderation_'+stamp,'password':'abcdef','displayName':'作品上传者'})['accessToken']
    version=api('/api/v1/benchmarks',owner,{'spec':{'title':'管理验收 '+stamp,'category':'WRITING','prompt':'这是需要管理员实际阅读的测试提示词。请提交简洁说明。'}})
    vid=version['id'];api('/api/v1/versions/'+vid+'/request-review',owner,method='POST')
    checks=[];layouts=[];errors=[];shots=WORK/'previews';shots.mkdir(parents=True,exist_ok=True)
    with sync_playwright() as p:
        browser=p.chromium.launch();page=browser.new_page(viewport={'width':1280,'height':960})
        page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto(UI+'/login?redirect=/admin/reviews')
        page.locator('#lg-login').fill('admin_content_check');page.locator('#lg-pass').fill('synthetic-admin-check-only');page.get_by_role('button',name='登录',exact=True).click()
        expect(page.locator('#content-q')).to_be_visible()
        def go(path):page.evaluate('(path)=>document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)',path)
        def layout(name):
            for width,height in [(1280,960),(1024,768),(390,844)]:
                page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(150)
                assert not page.evaluate('document.documentElement.scrollWidth>innerWidth+1'),(name,width)
                for dialog in page.locator('[role=dialog]').all():
                    assert not dialog.evaluate('(el)=>el.scrollWidth>el.clientWidth+1'),(name,width,'dialog overflow')
                layouts.append({'page':name,'width':width,'height':height,'overflow':False})
            page.set_viewport_size({'width':1280,'height':960})
            for button in page.locator('.toasts button').all():button.click()
            page.screenshot(path=str(shots/(name+'.png')),full_page=True)
        page.locator('#content-q').fill(stamp);page.get_by_role('button',name='搜索',exact=True).click()
        expect(page.locator('main')).to_contain_text('共 1 条记录')
        expect(page.locator('main')).to_contain_text('无需配置')
        layout('review-list')
        page.get_by_role('button',name='查看并审核',exact=True).click()
        dialog=page.get_by_role('dialog')
        expect(dialog).to_contain_text('这是需要管理员实际阅读的测试提示词')
        expect(dialog).to_contain_text('作品上传者')
        expect(dialog).to_contain_text('判题配置：无需配置')
        layout('review-detail')
        page.get_by_role('button',name='通过审核',exact=True).click()
        expect(page.locator('#content-note')).to_have_value('')
        page.get_by_role('button',name='确认通过审核',exact=True).click()
        expect(dialog.get_by_role('button',name='下架此版本',exact=True)).to_be_visible()
        version=api('/api/v1/versions/'+vid);assert version['status']=='PUBLISHED'
        page.get_by_role('button',name='关闭详情',exact=True).click()
        expect(page.locator('main')).to_contain_text('共 0 条记录')
        checks.append('Admin searches real pending content, reads private draft prompt and owner, sees manual scoring needs no grader, and approves with empty note; queue refreshes')
        # A second real fixture verifies rejection reasons and state-specific filters.
        rejected=api('/api/v1/benchmarks',owner,{'spec':{'title':'退回验收 '+stamp,'category':'WRITING','prompt':'审核后退回的合成测试。'}})
        api('/api/v1/versions/'+rejected['id']+'/request-review',owner,method='POST')
        go('/admin/reviews?id='+rejected['id'])
        expect(page.get_by_role('dialog')).to_contain_text('退回验收 '+stamp)
        page.get_by_role('button',name='退回修改',exact=True).click();page.locator('#content-note').fill('请补充更明确的验收条件。')
        page.get_by_role('button',name='确认退回修改',exact=True).click()
        expect(page.get_by_role('dialog')).to_contain_text('请补充更明确的验收条件。')
        assert api('/api/v1/versions/'+rejected['id'],owner)['status']=='REJECTED'
        page.get_by_role('button',name='关闭详情',exact=True).click()
        # Same persisted artifact goes through hide and restore; no reseal or rewriting.
        s=api('/api/v1/versions/'+vid+'/submissions',owner,{'manifestHash':version['manifestHash'],'run':{'model':'测试模型 '+stamp},'textContent':'管理员应该能在公开前后完整阅读的合成作品。'})
        sid=s['id'];sealed=api('/api/v1/submissions/'+sid+'/seal',owner,method='POST')
        go('/admin/submissions?versionId='+vid)
        expect(page.locator('main')).to_contain_text('测试模型 '+stamp)
        layout('submission-list')
        page.get_by_role('button',name='查看与管理',exact=True).click()
        expect(page.get_by_role('dialog')).to_contain_text('管理员应该能在公开前后完整阅读的合成作品')
        page.get_by_role('button',name='隐藏此作品',exact=True).click();page.locator('#content-note').fill('需要复核的内容。')
        page.get_by_role('button',name='确认隐藏作品',exact=True).click()
        expect(page.get_by_role('button',name='恢复此作品',exact=True)).to_be_visible()
        expect(page.get_by_role('dialog')).to_contain_text('需要复核的内容。')
        layout('hidden-artifact-detail')
        page.get_by_role('button',name='恢复此作品',exact=True).click();page.locator('#content-note').fill('已复核，恢复展示。')
        # A slow response must keep the dialog open and block a repeated submission.
        def delay_response(route):
            response=route.fetch()
            expect(page.get_by_role('dialog')).to_have_attribute('aria-busy','true')
            expect(page.get_by_role('button',name='保存中…',exact=True)).to_be_disabled()
            expect(page.get_by_role('button',name='关闭详情',exact=True)).to_be_disabled()
            page.keyboard.press('Escape')
            expect(page.get_by_role('dialog')).to_be_visible()
            route.fulfill(response=response)
        page.route('**/api/v1/admin/submissions/'+sid+'/restore',delay_response)
        page.get_by_role('button',name='确认恢复作品',exact=True).click()
        expect(page.get_by_role('button',name='隐藏此作品',exact=True)).to_be_visible()
        restored=api('/api/v1/submissions/'+sid)
        assert restored['contentHash']==sealed['contentHash'] and restored['run']==sealed['run']
        page.get_by_role('dialog').get_by_text('最近操作记录',exact=False).click()
        expect(page.get_by_role('dialog')).to_contain_text('恢复作品')
        expect(page.get_by_role('dialog')).to_contain_text('已复核，恢复展示。')
        checks.append('While a save response is pending, submit and close controls are disabled and Escape cannot close the dialog')
        checks.append('Reject records the author-facing reason; published artifact can be inspected, hidden and restored with private notes and audit history while hash and run declaration stay unchanged')
        page.get_by_role('button',name='关闭详情',exact=True).click()
        go('/admin/reviews?status=PUBLISHED&id='+vid)
        expect(page.get_by_role('button',name='下架此版本',exact=True)).to_be_visible()
        page.get_by_role('button',name='下架此版本',exact=True).click();page.locator('#content-note').fill('完成隔离验收后下架测试基准。')
        page.get_by_role('button',name='确认下架基准',exact=True).click()
        expect(page.get_by_role('dialog')).to_contain_text('已下架')
        assert api('/api/v1/versions/'+vid,admin)['status']=='WITHDRAWN'
        checks.append('Published benchmark is withdrawn by selecting its actual record; admin can still inspect it without manually entering IDs')
        browser.close()
    assert not errors,errors
    report={'passed':True,'checks':checks,'layouts':layouts,'pageErrors':errors,'realModelCalls':0,'productionMutations':False}
    (WORK/'browser-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False,indent=2))

if __name__=='__main__':main()
