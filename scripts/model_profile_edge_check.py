"""Isolated real-API checks for partial panels, configuration choice and stale UI responses."""
import importlib.util
import json
from pathlib import Path
import subprocess
import uuid
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/model-profile-20260924'
UI = 'http://127.0.0.1:5176'
spec = importlib.util.spec_from_file_location('fixture_api', ROOT / 'frontend/tests/browser_review.py')
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)


def main():
    info = json.loads(subprocess.check_output(['docker', 'inspect', 'openbenchhub-smoke-api'], text=True))[0]
    assert info['Config']['Labels']['io.openbenchhub.purpose'] == 'smoke'
    assert any(x.startswith('DB_URL=') and '/openbenchhub_test?' in x for x in info['Config']['Env'])
    f = json.loads((WORK / 'fixtures.json').read_text(encoding='utf-8'))
    accounts = {}
    for role in ['author', 'admin']:
        who = f['accounts'][role]
        accounts[role] = base.api('/api/v1/auth/login', 'POST', {'login':who['user']['login'], 'password':who['password']})
    admin = accounts['admin']['accessToken']
    name = '演示配置选择 ' + uuid.uuid4().hex[:8]
    model = base.api('/api/v1/admin/model-identities', 'POST', {'displayName':name, 'manufacturer':'隔离演示', 'revision':'1', 'variant':'', 'description':'配置隔离验收，未调用真实模型', 'note':'Synthetic UI edge acceptance'}, admin)
    version = f['versions'][0]
    for harness in ['演示 Agent A', '演示 Agent B']:
        run = {'model':name, 'provider':'演示 API 来源', 'harness':harness, 'harnessVersion':'1.0', 'attempts':1, 'humanEdited':False, 'networkUsed':False, 'durationSeconds':0, 'totalTokens':0, 'notes':'Synthetic fixture. No model called.'}
        submission = base.api('/api/v1/versions/'+version['id']+'/submissions', 'POST', {'manifestHash':version['manifestHash'], 'modelIdentityId':model['id'], 'run':run, 'textContent':'仅供配置选择功能验收'}, accounts['author']['accessToken'], {'Idempotency-Key':'edge-'+uuid.uuid4().hex})
        base.api('/api/v1/submissions/'+submission['id']+'/seal', 'POST', token=accounts['author']['accessToken'])
    checks, errors = [], []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width':1280,'height':960})
        page.on('pageerror', lambda e: errors.append(str(e)))
        page.goto(UI+'/models/'+f['nova']['id'])
        expect(page.locator('.score-big')).to_have_text('—')
        expect(page.locator('.profile-grid')).to_contain_text('50%')
        expect(page.locator('.radar polygon.shape')).to_have_count(0)
        expect(page.locator('.radar circle.dot')).to_have_count(3)
        checks.append('Partial coverage has three observed radar dots, no filled polygon and no composite score')
        page.get_by_role('button', name='平台受控运行', exact=True).click()
        expect(page.locator('main')).to_contain_text('尚无公开成绩')
        expect(page.locator('.score-big')).to_have_count(0)
        checks.append('Switching source clears community scores and displays the actual empty platform state')
        page.goto(UI+'/models/'+model['id']+'?scope=VERSION&contextId='+version['id'])
        expect(page.locator('#profile-config option')).to_have_count(3)
        expect(page.locator('#profile-config')).to_have_value('')
        expect(page.locator('.profile-grid')).to_have_count(0)
        key = page.locator('#profile-config option').nth(1).get_attribute('value')
        page.locator('#profile-config').select_option(key)
        expect(page.locator('.profile-grid')).to_be_visible()
        page.wait_for_load_state('networkidle')
        assert 'configuration=' in page.url
        expect(page.locator('.result-block tbody tr')).to_have_count(1)
        checks.append('Multiple configurations require explicit selection and results are filtered to the selected configuration')
        # Delayed genuine API preview: changing the selection must discard the old response.
        who = f['accounts']['admin']
        page.goto(UI+'/login?redirect=/admin/model-identities')
        page.locator('#lg-login').fill(who['user']['login'])
        page.locator('#lg-pass').fill(who['password'])
        page.get_by_role('button', name='登录', exact=True).click()
        expect(page.locator('#mi-q')).to_be_visible()
        page.locator('#mi-q').fill(name)
        page.get_by_role('button', name='查询', exact=True).click()
        page.locator('tr').filter(has_text=name).get_by_role('button', name='合并…', exact=True).click()
        dialog = page.get_by_role('dialog')
        page.locator('#mi-m-q').fill('Atlas')
        dialog.get_by_role('button', name='检索', exact=True).click()
        dialog.get_by_role('button', name=f['atlas']['displayName'], exact=False).click()
        held = []
        def delay(route):
            held.append((route, route.fetch()))
        page.route('**/merge-preview?*', delay)
        dialog.get_by_role('button', name='预览影响', exact=True).click()
        page.wait_for_timeout(400)
        assert held
        dialog.get_by_role('button', name='重选', exact=True).click()
        held[0][0].fulfill(response=held[0][1])
        page.wait_for_timeout(150)
        expect(page.locator('#mi-m-note')).not_to_be_visible()
        expect(dialog.get_by_role('button', name='确认合并', exact=True)).to_be_disabled()
        dialog.get_by_role('button', name='取消', exact=True).click()
        checks.append('Changing the merge target discards an in-flight real preview response')
        page.unroute('**/merge-preview?*', delay)
        # Delay a real metadata write and test navigation guard; no ranking fields are changed.
        page.locator('tr').filter(has_text=name).get_by_role('button', name='编辑', exact=True).click()
        page.locator('#mi-e-note').fill('Synthetic delayed write guard acceptance')
        pending = []
        def delay_write(route):
            if route.request.method == 'PUT':
                pending.append((route, route.fetch()))
            else:
                route.continue_()
        page.route('**/api/v1/admin/model-identities/'+model['id'], delay_write)
        dialog.get_by_role('button', name='保存', exact=True).click()
        page.wait_for_timeout(300)
        assert pending
        expect(page.locator('#mi-e-name')).to_be_disabled()
        page.evaluate('()=>{void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push("/models")}')
        page.wait_for_timeout(150)
        expect(page).to_have_url(UI+'/admin/model-identities')
        pending[0][0].fulfill(response=pending[0][1])
        expect(dialog).not_to_be_visible()
        checks.append('While a real write is in flight, fields and in-app navigation are blocked until completion')
        assert not errors, errors
        browser.close()
    report = {'passed':True, 'synthetic':True, 'modelCalls':0, 'checks':checks, 'consoleErrors':errors}
    (WORK/'browser-edge-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False))


if __name__ == '__main__':
    main()
