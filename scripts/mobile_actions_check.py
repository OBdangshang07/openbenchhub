"""Touch workflows on isolated data, including navigation, publishing, voting and role management."""
import argparse,json,uuid,re
from pathlib import Path
from playwright.sync_api import sync_playwright,expect
from mobile_check_fixtures import fixtures,WORK,api

UI='http://localhost:5186'
def main():
    parser=argparse.ArgumentParser();parser.add_argument('--engine',default='chromium',choices=['chromium','webkit']);args=parser.parse_args()
    f=fixtures();checks=[];errors=[];stamp=uuid.uuid4().hex[:8];out=WORK/('actions-'+args.engine);out.mkdir(exist_ok=True)
    (out/'report.json').write_text(json.dumps({'passed':False,'status':'running','engine':args.engine}),encoding='utf-8')
    with sync_playwright() as p:
        browser=getattr(p,args.engine).launch();page=browser.new_page(viewport={'width':390,'height':844},is_mobile=True,has_touch=True,device_scale_factor=1)
        page.set_default_timeout(10000);page.on('pageerror',lambda e:errors.append(str(e)))
        def go(path):
            page.evaluate('(p)=>{void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(p)}',path);expect(page).to_have_url(UI+path)
        def tap(control):
            control.scroll_into_view_if_needed();control.tap()
        def shot(name):
            while page.locator('.toasts button').count():page.locator('.toasts button').first.click()
            page.screenshot(path=str(out/(name+'.png')),timeout=10000)
        def check_dialog():
            d=page.get_by_role('dialog');expect(d).to_be_visible()
            assert d.evaluate('(el)=>{const r=el.getBoundingClientRect();return r.left>=0&&r.right<=innerWidth+1&&r.top>=0&&r.bottom<=innerHeight+1}')
            assert not d.evaluate('(el)=>el.scrollWidth>el.clientWidth+1')
            return d
        page.goto(UI+'/explore')
        nav=page.locator('.bottom-bar')
        expect(nav).to_be_visible();expect(nav.get_by_role('link')).to_have_count(4)
        assert page.locator('.masthead').bounding_box()['height']<=100
        for name,path in [('首页','/'),('基准库','/explore'),('排行榜','/rankings')]:
            tap(nav.get_by_role('link',name=re.compile(name+'$')));expect(page).to_have_url(UI+path)
            expect(nav.get_by_role('link',name=re.compile(name+'$'))).to_have_attribute('aria-current','page')
        tap(page.locator('.menu-toggle'));expect(page.locator('#site-menu')).to_be_visible()
        page.keyboard.press('Escape');expect(page.locator('.menu-toggle')).to_have_attribute('aria-expanded','false')
        tap(page.locator('.menu-toggle'));tap(page.locator('#site-menu').get_by_role('link',name='模型目录',exact=False));expect(page).to_have_url(UI+'/models')
        expect(page.locator('.menu-toggle')).to_have_attribute('aria-expanded','false')
        tap(page.locator('.menu-search'));expect(page.get_by_role('textbox',name='搜索基准')).to_be_focused();expect(nav).to_be_hidden()
        page.get_by_role('textbox',name='搜索基准').fill('mobile');page.keyboard.press('Enter');expect(page).to_have_url(UI+'/explore?q=mobile');expect(nav).to_be_visible()
        tap(page.locator('.menu-search'));page.keyboard.press('Escape');expect(nav).to_be_visible();expect(page.locator('.menu-toggle')).to_be_focused()
        checks.append('Four bottom destinations, current state, more-menu Escape and route-close work with touch')
        tap(nav.get_by_role('link',name=re.compile('我的$')));expect(page.locator('#lg-login')).to_be_visible()
        tap(page.get_by_role('link',name='注册账号',exact=True))
        page.locator('#rg-login').fill('mobile_touch_'+stamp);page.locator('#rg-name').fill('手机流程验收');page.locator('#rg-pass').fill('abcdef');page.locator('#rg-confirm').fill('abcdef')
        for control in page.locator('main input').all():assert control.evaluate('(el)=>parseFloat(getComputedStyle(el).fontSize)>=16')
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/api/v1/auth/register')) as response:
            tap(page.get_by_role('button',name='注册账号',exact=True))
        assert response.value.status==201,('Registration response',response.value.status,response.value.text())
        session=response.value.json();expect(page).to_have_url(UI+'/me');expect(nav).to_be_visible()
        checks.append('My tab sends guest through registration and back to profile; Chinese display name and six-character password work')
        go('/new/benchmark');page.locator('#spec-title').fill('手机创建测试 '+stamp);page.locator('#spec-category').select_option('WRITING');page.locator('#spec-prompt').fill('仅用于隔离移动端验收。')
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/api/v1/benchmarks')) as response:
            tap(page.get_by_role('button',name='创建并提交审核',exact=True))
        created=response.value.json();expect(page).to_have_url(UI+'/me/versions');expect(page.locator('main')).to_contain_text('手机创建测试 '+stamp)
        assert api('/api/v1/versions/'+created['id'],session['accessToken'])['status']=='IN_REVIEW'
        shot('my-benchmarks');checks.append('Three-field benchmark creation submits review and returns to readable mobile list')
        go('/versions/'+f['versions']['WRITING']['id']+'/submit')
        page.locator('#sub-text-content').fill('手机发布操作的合成测试作品。');page.locator('#sub-run-model').fill('手机合成测试模型 '+stamp)
        tap(page.get_by_role('button',name='发布作品',exact=True));d=check_dialog();shot('publish-dialog')
        tap(d.get_by_role('button',name='取消',exact=True));expect(d).to_have_count(0)
        tap(page.get_by_role('button',name='发布作品',exact=True));d=check_dialog()
        with page.expect_response(lambda r:r.request.method=='POST' and r.url.endswith('/seal')) as response:
            tap(d.get_by_role('button',name='确认发布',exact=True))
        assert response.value.status==200;expect(page.locator('main')).to_contain_text('作品已公开发布');checks.append('Publishing confirmation stays within phone viewport; cancel leaves the form intact and confirmed publish succeeds')
        go('/versions/'+f['pairVersion']['id']+'/pairs');expect(page.locator('.pair-grid')).to_be_visible()
        for frame in page.locator('.pair-grid iframe').all():
            frame.scroll_into_view_if_needed()
            button=frame.content_frame.get_by_role('button',name='测试按钮',exact=True);tap(button);expect(frame.content_frame.get_by_role('button',name='已点击',exact=True)).to_be_visible()
        button=page.get_by_role('button',name='不相上下',exact=True);button.scroll_into_view_if_needed()
        assert button.bounding_box()['y']+button.bounding_box()['height']<=nav.bounding_box()['y']+1
        tap(button);expect(page.locator('.vote-bar')).to_contain_text('已投票');checks.append('Both anonymous previews interact; mobile voting controls remain above bottom navigation and vote succeeds')
        if page.get_by_role('checkbox').count():
            tap(page.get_by_role('checkbox').first);expect(nav).to_be_visible()
        go('/suites/'+f['suite']['id']);expect(page.locator('.matrix tbody tr')).not_to_have_count(0)
        matrix=page.locator('.matrix');matrix.scroll_into_view_if_needed();shot('suite-ranking')
        matrix.evaluate('(el)=>{el.scrollLeft=el.scrollWidth}');tap(matrix.locator('summary').first);expect(matrix.locator('.parts').first).to_be_visible()
        matrix.evaluate('(el)=>{el.scrollLeft=0}');tap(matrix.locator('.model-link').first);expect(page.locator('.profile-grid')).to_be_visible()
        page.locator('.profile-grid').scroll_into_view_if_needed();shot('model-panel')
        page.set_viewport_size({'width':844,'height':390});expect(nav).to_be_visible();assert not page.evaluate('document.documentElement.scrollWidth>innerWidth+1')
        page.set_viewport_size({'width':390,'height':844});expect(nav).to_be_visible()
        checks.append('Real synthetic suite matrix scrolls, expands details, opens model radar panel; navigation survives orientation and checkbox focus')
        # New browser session isolates super-admin UI without changing the ordinary user's session.
        page.close();page=browser.new_page(viewport={'width':390,'height':844},is_mobile=True,has_touch=True);page.set_default_timeout(10000);page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto(UI+'/login?redirect=/admin/users');page.locator('#lg-login').fill(f['admin']['user']['login']);page.locator('#lg-pass').fill(f['admin']['password']);tap(page.get_by_role('button',name='登录',exact=True))
        search=page.get_by_role('textbox',name='搜索用户');expect(search).to_be_visible();search.fill(session['user']['login']);tap(page.get_by_role('main').get_by_role('button',name='搜索',exact=True))
        expect(page.locator('tbody tr')).to_have_count(1);tap(page.get_by_role('button',name='任命管理员',exact=True));d=check_dialog();page.locator('#role-note').fill('隔离手机验收');shot('admin-role-dialog')
        tap(d.get_by_role('button',name='确认任命',exact=True));expect(page.get_by_role('button',name='取消管理员',exact=True)).to_be_visible()
        tap(page.get_by_role('button',name='取消管理员',exact=True));page.locator('#role-note').fill('隔离手机验收结束');tap(page.get_by_role('button',name='确认取消管理员',exact=True));expect(page.get_by_role('button',name='任命管理员',exact=True)).to_be_visible()
        checks.append('Mobile super administrator can find a user and appoint/revoke via fully reachable protected dialogs')
        browser.close()
    assert not errors,errors
    report={'passed':True,'engine':args.engine,'checks':checks,'pageErrors':errors,'productionTouched':False}
    (out/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps(report,ensure_ascii=False))

if __name__=='__main__':main()
