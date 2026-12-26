"""Verify actual personal-page order on mobile and account-setting columns on desktop."""
import argparse,json
from playwright.sync_api import sync_playwright,expect
from mobile_check_fixtures import fixtures,WORK

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--engine',choices=['chromium','webkit'],default='chromium');args=parser.parse_args();f=fixtures();user=f['reviewer'];records=[];out=WORK/('me-final-'+args.engine);out.mkdir(exist_ok=True)
    with sync_playwright() as p:
        browser=getattr(p,args.engine).launch();page=browser.new_page(viewport={'width':390,'height':844},is_mobile=True,has_touch=True)
        page.goto('http://localhost:5186/login');page.locator('#lg-login').fill(user['user']['login']);page.locator('#lg-pass').fill(user['password']);page.get_by_role('button',name='登录',exact=True).click();expect(page).to_have_url('http://localhost:5186/me');expect(page.locator('.me-drawer')).to_be_visible()
        for width,height in [(320,740),(360,800),(390,844),(430,932),(768,1024),(1280,960)]:
            page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(120)
            r=page.evaluate('''()=>{let o={};for(const [k,s] of Object.entries({id:'.me-id',cards:'.me-drawer',name:'.me-set-name',password:'.me-set-pw'})){let r=document.querySelector(s).getBoundingClientRect();o[k]={left:r.left,top:r.top,bottom:r.bottom};}return o}''')
            if width<=760:assert r['id']['bottom']<=r['cards']['top']+1 and r['cards']['bottom']<=r['name']['top']+1,r
            if width>=901:assert abs(r['id']['left']-r['name']['left'])<1 and r['password']['left']>r['id']['left'],r
            assert page.evaluate('document.documentElement.scrollWidth<=innerWidth+1');records.append({'width':width,'correctOrderAndLayout':True})
            if width in [390,1280]:page.screenshot(path=str(out/(str(width)+'.png')))
        browser.close()
    report={'engine':args.engine,'checks':records,'productionTouched':False};(out/'report.json').write_text(json.dumps(report,indent=2));print(json.dumps(report))

if __name__=='__main__':main()
