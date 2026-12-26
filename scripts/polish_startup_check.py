"""A stalled session lookup must not leave a blank page or destroy the valid browser cookie."""
import argparse,json
from playwright.sync_api import sync_playwright,expect
from mobile_check_fixtures import fixtures,WORK


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--engine',choices=['chromium','webkit'],default='chromium');args=parser.parse_args()
    f=fixtures();ui='http://localhost:5186';errors=[]
    with sync_playwright() as p:
        browser=getattr(p,args.engine).launch();context=browser.new_context(viewport={'width':390,'height':844},is_mobile=True,has_touch=True)
        login=context.request.post(ui+'/api/v1/auth/browser/login',data={'login':f['author']['user']['login'],'password':f['author']['password']},headers={'Origin':ui,'X-OBH-Browser':'1'});assert login.status==200
        cookie=next(c for c in context.cookies() if c['name']=='obh_session')['value'];held=[]
        context.route('**/api/v1/auth/browser/session',lambda route:held.append(route))
        page=context.new_page();page.on('pageerror',lambda e:errors.append(str(e)));page.goto(ui+'/explore',wait_until='domcontentloaded')
        expect(page.get_by_text('正在确认登录状态',exact=False)).to_be_visible(timeout=4000)
        banner=page.get_by_role('status').filter(has_text='暂时无法连接服务确认登录状态');expect(banner).to_be_visible(timeout=12000)
        assert page.evaluate('!!document.querySelector("#app").__vue_app__')
        assert next(c for c in context.cookies() if c['name']=='obh_session')['value']==cookie
        # Release the artificial held server route after the browser has itself timed out.
        for route in held:
            route.abort()
        context.unroute('**/api/v1/auth/browser/session')
        with page.expect_response('**/api/v1/auth/browser/session') as restored:
            banner.get_by_role('button',name='重试',exact=True).click()
        assert restored.value.status==200;expect(banner).to_have_count(0)
        page.evaluate('document.querySelector("#app").__vue_app__.config.globalProperties.$router.push("/me")');expect(page).to_have_url(ui+'/me');expect(page.get_by_role('button',name='退出登录',exact=True)).to_be_visible();browser.close()
    assert not errors,errors
    report={'engine':args.engine,'visibleStartupState':True,'stalledLookupAborted':True,'publicPageLoadsAfterTimeout':True,'validCookiePreserved':True,'retryRestoresSession':True,'pageErrors':errors,'productionTouched':False}
    (WORK/('startup-'+args.engine+'.json')).write_text(json.dumps(report,indent=2));print(json.dumps(report))


if __name__=='__main__':main()
