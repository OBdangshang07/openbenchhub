"""Boundary journeys on isolated MySQL: stale drafts, failed logout, real upload cancellation."""
import json,time
from playwright.sync_api import sync_playwright,expect
from mobile_check_fixtures import fixtures,WORK,api


def main():
    f=fixtures();ui='http://localhost:5186';passed=[];out=WORK/'edge-journeys';out.mkdir(exist_ok=True)
    with sync_playwright() as p:
        browser=p.chromium.launch();context=browser.new_context(viewport={'width':390,'height':844},is_mobile=True,has_touch=True);page=context.new_page();page.on('dialog',lambda d:d.accept());page.set_default_timeout(12000)
        page.goto(ui+'/login');page.locator('#lg-login').fill(f['author']['user']['login']);page.locator('#lg-pass').fill(f['author']['password']);page.get_by_role('button',name='登录',exact=True).click();expect(page).to_have_url(ui+'/me')
        context.set_offline(True);page.get_by_role('button',name='退出登录',exact=True).click();expect(page.get_by_text('暂时无法连接服务',exact=False).first).to_be_visible();expect(page).to_have_url(ui+'/me');context.set_offline(False);page.reload();expect(page.get_by_role('button',name='退出登录',exact=True)).to_be_visible();passed.append('failed logout preserves session and offers retry')
        draft=api('/api/v1/benchmarks',f['author']['accessToken'],{'spec':{'title':'隔离过期草稿测试 '+str(time.time_ns()),'category':'WRITING','prompt':'Initial task'}})
        page.goto(ui+'/versions/'+draft['id']+'/edit');expect(page.locator('#spec-prompt')).to_have_value('Initial task');page.locator('#spec-prompt').fill('Local unsaved edit');page.wait_for_timeout(800)
        spec=draft['spec'];spec['prompt']='Newer server content';api('/api/v1/versions/'+draft['id'],f['author']['accessToken'],{'expectedRevision':draft['revision'],'spec':spec},method='PUT')
        page.reload();expect(page.locator('#spec-prompt')).to_have_value('Newer server content');restore=page.get_by_role('button',name='恢复草稿',exact=True);assert restore.count()==0 or restore.is_disabled();expect(page.get_by_text('服务端已有更新',exact=False).first).to_be_visible();passed.append('stale local draft cannot overwrite newer server revision')
        page.goto(ui+'/versions/'+f['versions']['FRONTEND']['id']+'/submit');expect(page.locator('input[type=file]')).to_be_visible()
        cdp=context.new_cdp_session(page);cdp.send('Network.enable');cdp.send('Network.emulateNetworkConditions',{'offline':False,'latency':100,'downloadThroughput':1000000,'uploadThroughput':16000})
        page.locator('input[type=file]').set_input_files({'name':'取消上传测试.html','mimeType':'text/html','buffer':b'<!doctype html><p>'+b'x'*500000+b'</p>'})
        cancel=page.get_by_role('button',name='取消',exact=True);expect(cancel).to_be_visible();expect(cancel).to_be_enabled();page.wait_for_timeout(800);cancel.click();expect(cancel).to_have_count(0);cdp.send('Network.emulateNetworkConditions',{'offline':False,'latency':0,'downloadThroughput':-1,'uploadThroughput':-1});assert page.get_by_text('文件已就绪',exact=False).count()==0;passed.append('real throttled XHR can cancel without successful attachment')
        page.locator('input[type=file]').set_input_files({'name':'取消后重试.html','mimeType':'text/html','buffer':b'<!doctype html><p>isolated retry</p>'});expect(page.get_by_text('取消后重试.html',exact=False).first).to_be_visible();passed.append('cancelled upload can be retried with a new file')
        context.clear_cookies();page.goto(ui+'/account/email-confirm#token=isolated-invalid-token');expect(page.get_by_role('link',name='前往登录',exact=True)).to_be_visible();assert '#' not in page.url
        page.get_by_role('link',name='前往登录',exact=True).click();assert 'isolated-invalid-token' not in page.url and '%23token' not in page.url;passed.append('email token stays out of login URL and persisted storage')
        assert 'isolated-invalid-token' not in json.dumps(context.storage_state()['origins'])
        page.locator('#lg-login').fill(f['author']['user']['login']);page.locator('#lg-pass').fill(f['author']['password'])
        with page.expect_request('**/api/v1/auth/email/confirm') as confirmation:
            page.get_by_role('button',name='登录',exact=True).click()
        assert confirmation.value.post_data_json=={'token':'isolated-invalid-token'}
        expect(page).to_have_url(ui+'/account/email-confirm');assert 'isolated-invalid-token' not in json.dumps(context.storage_state()['origins']);passed.append('email confirmation token survives SPA login roundtrip only in memory')
        browser.close()
    report={'passed':passed,'synthetic':True,'productionTouched':False};(out/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps(report,ensure_ascii=False))


if __name__=='__main__':main()
