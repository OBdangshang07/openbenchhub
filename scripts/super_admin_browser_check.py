"""Real Chromium role-management journey on the isolated test stack."""
import json
from pathlib import Path
import subprocess
import uuid
import requests
from playwright.sync_api import sync_playwright,expect
from community_comparison_check import api

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/super-admin-20260925'
UI='http://localhost:5186'

def main():
    container=json.loads(subprocess.check_output(['docker','inspect','obh-super-admin-api'],text=True))[0]
    assert any(v.startswith('TEST_DB_URL=') and '/openbenchhub_test?' in v for v in container['Config']['Env'])
    root_login='super_admin_check';password='synthetic-super-check-only'
    root=api('/api/v1/auth/login',body={'login':root_login,'password':password})
    assert root['user']['role']=='SUPER_ADMIN'
    login='role_browser_'+uuid.uuid4().hex[:10]
    user=api('/api/v1/auth/register',body={'login':login,'password':'abcdef','displayName':'待任命的中文用户'})
    uid=user['user']['id'];token=root['accessToken']
    checks=[];layouts=[];errors=[];shots=WORK/'previews';shots.mkdir(parents=True,exist_ok=True)
    with sync_playwright() as p:
        browser=p.chromium.launch();page=browser.new_page(viewport={'width':1280,'height':960});page.set_default_timeout(10000)
        page.on('pageerror',lambda e:errors.append(str(e)))
        def sign_in(page,account,secret):
            page.goto(UI+'/login?redirect=/admin/users');page.locator('#lg-login').fill(account);page.locator('#lg-pass').fill(secret);page.get_by_role('button',name='登录',exact=True).click()
            expect(page.get_by_role('textbox',name='搜索用户')).to_be_visible()
        def search(value,count=1):
            page.get_by_role('textbox',name='搜索用户').fill(value);page.get_by_role('button',name='搜索',exact=True).click()
            expect(page.locator('tbody tr')).to_have_count(count)
        def layout(name):
            for width,height in [(1280,960),(1024,768),(390,844)]:
                page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(150)
                assert not page.evaluate('document.documentElement.scrollWidth>innerWidth+1'),(name,width)
                for dialog in page.locator('[role=dialog]').all():assert not dialog.evaluate('(el)=>el.scrollWidth>el.clientWidth+1'),(name,width,'dialog')
                layouts.append({'page':name,'width':width,'height':height,'overflow':False})
            page.set_viewport_size({'width':1280,'height':960})
            while page.locator('.toasts button').count():page.locator('.toasts button').first.click()
            page.screenshot(path=str(shots/(name+'.png')),full_page=True,timeout=10000)
        sign_in(page,root_login,password);search(login)
        page.get_by_role('button',name='任命管理员',exact=True).click()
        expect(page.get_by_role('button',name='确认任命',exact=True)).to_be_disabled()
        page.get_by_role('button',name='取消',exact=True).click()
        assert api('/api/v1/auth/me',user['accessToken'])['role']=='USER'
        page.get_by_role('button',name='任命管理员',exact=True).click();page.locator('#role-note').fill('隔离浏览器测试：协助审核内容')
        layout('appoint-admin-dialog')
        def delayed(route):
            response=route.fetch();expect(page.get_by_role('dialog')).to_have_attribute('aria-busy','true')
            expect(page.get_by_role('button',name='提交中…',exact=True)).to_be_disabled()
            page.keyboard.press('Escape');expect(page.get_by_role('dialog')).to_be_visible();route.fulfill(response=response)
        page.route('**/api/v1/admin/users/'+uid+'/role',delayed)
        page.get_by_role('button',name='确认任命',exact=True).click();expect(page.get_by_role('button',name='取消管理员',exact=True)).to_be_visible()
        page.unroute('**/api/v1/admin/users/'+uid+'/role',delayed)
        assert requests.get('http://localhost:18086/api/v1/auth/me',headers={'Authorization':'Bearer '+user['accessToken']},timeout=10).status_code==401
        layout('super-admin-users')
        normal=browser.new_page();normal.set_default_timeout(10000);normal.on('pageerror',lambda e:errors.append(str(e)))
        sign_in(normal,login,'abcdef')
        expect(normal.get_by_role('button',name='任命管理员',exact=True)).to_have_count(0)
        expect(normal.get_by_role('button',name='取消管理员',exact=True)).to_have_count(0)
        checks.append('Super admin searches real user, cancel does not mutate, reason required, appointment invalidates old login; newly appointed admin accesses management without role controls')
        page.get_by_role('button',name='取消管理员',exact=True).click();page.locator('#role-note').fill('隔离浏览器测试：撤销职责')
        layout('revoke-admin-dialog');page.get_by_role('button',name='确认取消管理员',exact=True).click()
        expect(page.get_by_role('button',name='任命管理员',exact=True)).to_be_visible()
        normal.get_by_role('button',name='搜索',exact=True).click();expect(normal.locator('#lg-login')).to_be_visible()
        user_session=api('/api/v1/auth/login',body={'login':login,'password':'abcdef'})
        assert user_session['user']['role']=='USER'
        search(root_login);expect(page.locator('tbody')).to_contain_text('超级管理员');expect(page.locator('tbody button')).to_have_count(0)
        layout('protected-super-admin')
        search('没有此用户_'+uuid.uuid4().hex[:8],0);expect(page.locator('main')).to_contain_text('未找到用户')
        page.get_by_role('button',name='清空',exact=True).click();expect(page.get_by_role('textbox',name='搜索用户')).to_have_value('')
        checks.append('Revocation expires the open admin session; original owner has no disable or role button; empty user search can reset')
        events=api('/api/v1/admin/audit',token)
        assert {e['action'] for e in events if e['subjectId']==uid}>={'ADMIN_APPOINTED','ADMIN_REVOKED'}
        browser.close()
    assert not errors,errors
    report={'passed':True,'checks':checks,'layouts':layouts,'pageErrors':errors,'productionTouched':False}
    (WORK/'browser-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps(report,ensure_ascii=False))

if __name__=='__main__':main()
