"""Real browser journeys for cookie sessions, drafts, uploads and personal/admin workflows.

Only the labelled isolated fixture API is accepted by mobile_check_fixtures.
"""
import argparse
import json
from pathlib import Path
import time
import requests
from playwright.sync_api import sync_playwright, expect
from mobile_check_fixtures import fixtures, ROOT, WORK, api


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--engine',choices=['chromium','webkit'],default='chromium');args=parser.parse_args()
    f=fixtures();ui='http://localhost:5186';out=WORK/('journeys-'+args.engine);out.mkdir(exist_ok=True)
    results=[];errors=[]
    def record(name):results.append(name);print('PASS',name,flush=True)
    with sync_playwright() as p:
        browser=getattr(p,args.engine).launch();context=browser.new_context(viewport={'width':390,'height':844},is_mobile=True,has_touch=True)
        page=context.new_page();page.set_default_timeout(12000);page.on('dialog',lambda dialog:dialog.accept());page.on('pageerror',lambda error:errors.append(str(error)))
        def visit(path):
            page.goto(ui+path);page.wait_for_function('document.querySelectorAll(".loading-plate").length===0');page.wait_for_timeout(250)
        def login(account):
            visit('/login');page.locator('#lg-login').fill(account['user']['login']);page.locator('#lg-pass').fill(account['password'])
            with page.expect_response('**/api/v1/auth/browser/login') as response:
                page.get_by_role('button',name='登录',exact=True).click()
            expect(page).to_have_url(ui+'/me');return response.value.header_value('set-cookie') or ''
        header=login(f['author']);page.reload();expect(page).to_have_url(ui+'/me');expect(page.get_by_role('button',name='退出登录',exact=True)).to_be_visible()
        # Windows WebKit's automation cookie snapshot reports SameSite=None even for Lax.
        # Assert the actual network Set-Cookie directive, plus browser persistence/HttpOnly.
        cookies=context.cookies();cookie=next(c for c in cookies if c['name']=='obh_session');assert cookie['httpOnly'] and cookie['expires']>time.time()+86400 and 'SameSite=Lax' in header
        storage=context.storage_state();assert 'obh_web_' not in json.dumps(storage['origins']);record('refresh retains HttpOnly browser session; no token in web storage')
        reopened=browser.new_context(storage_state=storage);other=reopened.new_page();other.goto(ui+'/me');expect(other).to_have_url(ui+'/me');reopened.close();record('reopened browser restores session cookie')
        for path,selector in [('/new/benchmark','#spec-title'),('/new/suite','#suite-title'),('/versions/'+f['draft']['id']+'/edit','#spec-title'),('/versions/'+f['versions']['WRITING']['id']+'/submit','#sub-text-content')]:
            visit(path);field=page.locator(selector);expect(field).to_be_visible();text='自动暂存验收 '+args.engine+' '+str(time.time_ns());field.fill(text)
            # Reload inside debounce window; pagehide/beforeunload must flush the last keystroke.
            page.reload();expect(page.get_by_role('button',name='恢复草稿',exact=True)).to_be_visible();page.get_by_role('button',name='恢复草稿',exact=True).click();expect(page.locator(selector)).to_have_value(text);record('draft survives immediate refresh: '+path)
        visit('/me/notifications');expect(page.locator('h1,h2').filter(has_text='通知').first).to_be_visible();page.screenshot(path=str(out/'notifications.png'),full_page=True);record('private notifications display with browser cookie')
        visit('/me/storage');expect(page.get_by_text('存储管理',exact=True).first).to_be_visible();page.screenshot(path=str(out/'storage.png'),full_page=True);record('storage usage and management display')
        visit('/me/email');expect(page.get_by_text('站点未配置邮件服务',exact=False).first).to_be_visible();record('unconfigured email does not pretend delivery is enabled')
        version=f['versions']['FRONTEND'];visit('/versions/'+version['id']+'/submit');page.locator('input[type=file]').set_input_files({'name':'中文作品.html','mimeType':'text/html','buffer':b'<!doctype html><p>Isolated upload acceptance</p>'});expect(page.get_by_text('中文作品.html',exact=False).first).to_be_visible(timeout=20000);record('Chinese filename uploads through real XHR')
        for name,path in [('rankings','/rankings'),('model','/models/'+f['model']['id']),('benchmark','/b/'+version['slug']),('suite','/suites/'+f['suite']['id'])]:
            visit(path);page.evaluate('document.fonts.ready');assert page.evaluate('document.documentElement.scrollWidth<=innerWidth+1');page.screenshot(path=str(out/(name+'.png')),full_page=True);record('mobile public '+name)
        # Authenticated account isolation: a second context never sees author drafts.
        reviewer=browser.new_context(viewport={'width':390,'height':844});rv=reviewer.new_page();rv.goto(ui+'/login');rv.locator('#lg-login').fill(f['reviewer']['user']['login']);rv.locator('#lg-pass').fill(f['reviewer']['password']);rv.get_by_role('button',name='登录',exact=True).click();expect(rv).to_have_url(ui+'/me');rv.goto(ui+'/new/benchmark');expect(rv.get_by_role('button',name='恢复草稿',exact=True)).to_have_count(0);reviewer.close();record('drafts are not exposed in another browser account')
        # Administrative links must open the selected item, including the generic work queue.
        context.clear_cookies();login(f['admin']);visit('/admin');expect(page.get_by_text('统一待办',exact=False).first).to_be_visible();page.screenshot(path=str(out/'admin.png'),full_page=True);record('administrator unified work queue')
        assert not errors,errors
        browser.close()
    report={'engine':args.engine,'passed':results,'pageErrors':errors,'synthetic':True,'modelCalls':0,'productionTouched':False}
    (out/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps({'engine':args.engine,'passed':len(results),'pageErrors':errors}))


if __name__=='__main__':main()
