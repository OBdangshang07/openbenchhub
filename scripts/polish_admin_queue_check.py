"""Real admin queue navigation, approval, next-item handoff and owner notification (isolated only)."""
import argparse,json,time
from playwright.sync_api import sync_playwright,expect
from mobile_check_fixtures import fixtures,WORK,api


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--engine',choices=['chromium','webkit'],default='chromium');args=parser.parse_args()
    f=fixtures();ui='http://localhost:5186';created=[]
    for n in [1,2]:
        v=api('/api/v1/benchmarks',f['author']['accessToken'],{'spec':{'title':'隔离管理队列 '+str(time.time_ns())+'-'+str(n),'category':'WRITING','prompt':'仅用于审核操作验收，无真实模型调用。'}})
        api('/api/v1/versions/'+v['id']+'/request-review',f['author']['accessToken'],method='POST');created.append(v)
    errors=[];out=WORK/('admin-queue-'+args.engine);out.mkdir(exist_ok=True)
    with sync_playwright() as p:
        browser=getattr(p,args.engine).launch();page=browser.new_page(viewport={'width':390,'height':844},is_mobile=True,has_touch=True);page.set_default_timeout(12000);page.on('pageerror',lambda e:errors.append(str(e)))
        def login(account):
            page.goto(ui+'/login');page.locator('#lg-login').fill(account['user']['login']);page.locator('#lg-pass').fill(account['password']);page.get_by_role('button',name='登录',exact=True).click();expect(page).to_have_url(ui+'/me')
        login(f['admin']);page.goto(ui+'/admin');link=page.get_by_role('link',name=created[0]['spec']['title'],exact=True);expect(link).to_be_visible();link.click()
        dialog=page.get_by_role('dialog');expect(dialog).to_contain_text(created[0]['spec']['title']);dialog.get_by_role('button',name='通过审核',exact=True).click();dialog.get_by_role('button',name='确认通过审核',exact=True).click()
        next_link=dialog.get_by_role('link',name='处理下一项：',exact=False);expect(next_link).to_be_visible();href=next_link.get_attribute('href');next_title=next_link.inner_text().removeprefix('处理下一项：').strip();assert created[0]['id'] not in href
        page.screenshot(path=str(out/'approved-and-next.png'));next_link.click();expect(page).to_have_url(ui+href);expect(page.get_by_role('dialog')).to_contain_text(next_title);page.wait_for_load_state('networkidle')
        page.context.clear_cookies();login(f['author']);page.goto(ui+'/me/notifications');expect(page.get_by_text(created[0]['spec']['title'],exact=True)).to_be_visible();page.screenshot(path=str(out/'owner-notification.png'))
        browser.close()
    assert not errors,errors
    report={'engine':args.engine,'queueDeepLink':True,'approveAndNextItem':True,'ownerNotification':True,'pageErrors':errors,'productionTouched':False};(out/'report.json').write_text(json.dumps(report,indent=2));print(json.dumps(report))


if __name__=='__main__':main()
