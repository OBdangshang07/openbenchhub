"""Real Chromium acceptance and unmodified screenshots of the model/account UI.

Only the isolated :5176 frontend/:18082 API may be used. Scores are labelled fixtures.
"""
import argparse
import json
from pathlib import Path
import re
import subprocess
import uuid
from playwright.sync_api import sync_playwright, expect

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/model-profile-20260924'
SHOTS=WORK/'previews'
UI='http://127.0.0.1:5176'


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase',choices=['accounts','pages'])
    args=parser.parse_args()
    inspect=json.loads(subprocess.check_output(['docker','inspect','openbenchhub-smoke-api'],text=True))[0]
    assert inspect['Config']['Labels']['io.openbenchhub.purpose']=='smoke'
    assert any(x.startswith('DB_URL=') and '/openbenchhub_test?' in x for x in inspect['Config']['Env'])
    f=json.loads((WORK/'fixtures.json').read_text(encoding='utf-8'))
    SHOTS.mkdir(parents=True,exist_ok=True)
    checks=[]
    errors=[]
    layouts=[]
    with sync_playwright() as p:
        browser=p.chromium.launch()
        page=browser.new_page(viewport={'width':1280,'height':960},device_scale_factor=1)
        page.on('pageerror',lambda e:errors.append(str(e)))
        def go(path):
            page.evaluate('(path)=>document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)',path)
        def capture(name,full=True):
            page.evaluate('document.fonts.ready')
            page.screenshot(path=str(SHOTS/(name+'.png')),full_page=full)
        def login(who,path='/me'):
            page.goto(UI+'/login?redirect='+path)
            page.locator('#lg-login').fill(who['user']['login'])
            page.locator('#lg-pass').fill(who['password'])
            page.get_by_role('button',name='登录',exact=True).click()
            expect(page).to_have_url(UI+path)
        if args.phase=='accounts':
            page.goto(UI+'/register')
            expect(page.locator('#rg-name')).to_be_visible()
            capture('registration-1280')
            login_id='UI_Model_'+uuid.uuid4().hex[:12]
            page.locator('#rg-login').fill(login_id)
            page.locator('#rg-name').fill('中文测评用户')
            page.locator('#rg-pass').fill('12345')
            page.locator('#rg-confirm').fill('12345')
            page.get_by_role('button',name='注册账号',exact=True).click()
            expect(page).to_have_url(UI+'/register')
            expect(page.locator('.err')).to_contain_text('6')
            page.locator('#rg-pass').fill('中文密码六字')
            page.locator('#rg-confirm').fill('中文密码六字')
            page.get_by_role('button',name='注册账号',exact=True).click()
            expect(page).to_have_url(UI+'/me')
            expect(page.locator('main')).to_contain_text('中文测评用户')
            expect(page.locator('main')).to_contain_text('@'+login_id.lower())
            checks.append('Five-character password rejected; six Unicode characters + Chinese display name registered through UI')
            page.locator('#dn-name').fill('改名后的测评用户')
            page.get_by_role('button',name='保存显示名',exact=True).click()
            expect(page.locator('main')).to_contain_text('改名后的测评用户')
            capture('account-settings-1280')
            page.locator('#pw-cur').fill('中文密码六字')
            page.locator('#pw-new').fill('abcdef')
            page.locator('#pw-cf').fill('abcdef')
            page.get_by_role('button',name='修改密码',exact=True).click()
            expect(page).to_have_url(re.compile(r'/login'))
            page.locator('#lg-login').fill(login_id.upper())
            page.locator('#lg-pass').fill('abcdef')
            page.get_by_role('button',name='登录',exact=True).click()
            expect(page).to_have_url(UI+'/me')
            expect(page.locator('main')).to_contain_text('改名后的测评用户')
            checks.append('Rename and six-character password change succeed; old session ends and uppercase account ID logs in')
        else:
            routes=[('global-ranking','/rankings'),('suite-ranking','/suites/'+f['suite']['id']),('benchmark-ranking','/b/'+f['versions'][0]['slug']),('model-detail','/models/'+f['atlas']['id']),('partial-model','/models/'+f['nova']['id']),('empty-model','/models/'+f['empty']['id']),('model-directory','/models?q=演示模型')]
            for name,path in routes:
                page.goto(UI+path)
                expect(page.locator('main')).not_to_be_empty()
                page.wait_for_load_state('networkidle')
                if name == 'benchmark-ranking':
                    page.get_by_role('button', name='模型排行榜', exact=True).click()
                    expect(page.locator('.ranking-board')).to_be_visible()
                    page.wait_for_load_state('networkidle')
                if name == 'model-directory':
                    page.locator('#models-q').fill('演示模型')
                    page.wait_for_timeout(350)
                    page.wait_for_load_state('networkidle')
                assert '无法连接' not in page.locator('main').inner_text(),name
                for width,height in [(1280,960),(1024,768),(390,844)]:
                    page.set_viewport_size({'width':width,'height':height})
                    page.wait_for_timeout(150)
                    measurement=page.evaluate('({width:innerWidth,scroll:document.documentElement.scrollWidth})')
                    assert measurement['scroll']<=measurement['width']+1,(name,measurement)
                    capture(name+'-'+str(width))
                    layouts.append({'page':name,'width':width,'height':height,'horizontalOverflow':False})
                page.set_viewport_size({'width':1280,'height':960})
                if name in ['model-detail','partial-model']:
                    page.locator('.model-title').scroll_into_view_if_needed()
                    page.evaluate('()=>window.scrollTo(0,document.querySelector(".model-title").getBoundingClientRect().top+scrollY-24)')
                    capture(name+'-overview-1280',full=False)
                    page.locator('.profile-grid').screenshot(path=str(SHOTS/(name+'-panel-1280.png')))
                    if name == 'model-detail':
                        page.locator('.result-block').first.scroll_into_view_if_needed()
                        page.evaluate('()=>window.scrollTo(0,document.querySelector(".result-block").getBoundingClientRect().top+scrollY-85)')
                        capture('model-benchmark-results-1280',full=False)
                page.evaluate('window.scrollTo(0,0)')
            checks.append('Seven model/ranking routes render at 1280×960, 1024×768 and 390×844 without document overflow')
            for scope,path in [('GLOBAL','/rankings'),('SUITE','/suites/'+f['suite']['id']),('VERSION','/b/'+f['versions'][0]['slug'])]:
                page.goto(UI+path)
                if scope == 'VERSION':
                    page.get_by_role('button', name='模型排行榜', exact=True).click()
                link=page.locator('a[href*="/models/'+f['atlas']['id']+'"][href*="scope='+scope+'"]').first
                expect(link).to_be_visible()
                href=link.get_attribute('href')
                assert 'configuration=' in href and 'contextId=' in href and 'track=COMMUNITY' in href,href
                link.click()
                expect(page).to_have_url(re.compile('/models/'+f['atlas']['id']))
                page.wait_for_load_state('networkidle')
            checks.append('All three leaderboard levels open the model profile preserving configuration, source and fixed context')
        assert not errors,errors
        browser.close()
    report={'phase':args.phase,'checks':checks,'layouts':layouts,'consoleErrors':errors,'passed':True,'synthetic':True,'screenshots':str(SHOTS)}
    (WORK/('browser-'+args.phase+'-verification.json')).write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False))


if __name__=='__main__':main()
