"""Real upload-picker acceptance; saves only synthetic drafts on the isolated API."""
import json
import importlib.util
import uuid
from pathlib import Path
import subprocess
from urllib.parse import parse_qs, urlparse
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/model-profile-20260924'
UI = 'http://127.0.0.1:5176'


def main():
    info = json.loads(subprocess.check_output(['docker', 'inspect', 'openbenchhub-smoke-api'], text=True))[0]
    assert info['Config']['Labels']['io.openbenchhub.purpose'] == 'smoke'
    assert any(x.startswith('DB_URL=') and '/openbenchhub_test?' in x for x in info['Config']['Env'])
    f = json.loads((WORK / 'fixtures.json').read_text(encoding='utf-8'))
    spec = importlib.util.spec_from_file_location('fixture_api', ROOT / 'frontend/tests/browser_review.py')
    base = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(base)
    stored = WORK / 'picker-fixtures.json'
    if stored.exists():
        search_group = json.loads(stored.read_text(encoding='utf-8'))['query']
    else:
        who = f['accounts']['admin']
        admin = base.api('/api/v1/auth/login', 'POST', {'login':who['user']['login'], 'password':who['password']})['accessToken']
        search_group = '演示分页 '+uuid.uuid4().hex[:8]
        for index in range(9):
            base.api('/api/v1/admin/model-identities', 'POST', {'displayName':search_group+' '+str(index), 'manufacturer':'隔离演示', 'revision':'', 'variant':'', 'description':'仅用于选择器分页验收', 'note':'Synthetic pagination fixture'}, admin)
        stored.write_text(json.dumps({'query':search_group},ensure_ascii=False),encoding='utf-8')
    checks, errors = [], []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width':1280, 'height':960})
        page.on('pageerror', lambda e: errors.append(str(e)))
        path = '/versions/' + f['versions'][0]['id'] + '/submit'
        page.goto(UI + '/login?redirect=' + path)
        who = f['accounts']['author']
        page.locator('#lg-login').fill(who['user']['login'])
        page.locator('#lg-pass').fill(who['password'])
        page.get_by_role('button', name='登录', exact=True).click()
        expect(page).to_have_url(UI + path)
        picker = page.locator('#model-picker-q')
        held = []
        def delayed_search(route):
            if parse_qs(urlparse(route.request.url).query).get('q') == ['Atlas']:
                held.append((route, route.fetch()))
            else:
                route.continue_()
        page.route('**/api/v1/model-identities?*', delayed_search)
        picker.fill('Atlas')
        page.wait_for_timeout(450)
        assert held
        picker.fill('Nova')
        held[0][0].fulfill(response=held[0][1])
        expect(page.get_by_role('option').filter(has_text=f['atlas']['displayName'])).to_have_count(0)
        expect(page.get_by_role('option').filter(has_text=f['nova']['displayName'])).to_be_visible()
        page.unroute('**/api/v1/model-identities?*', delayed_search)
        checks.append('An old real search response is discarded immediately after changing the keyword')
        picker.fill(search_group)
        expect(page.get_by_role('option')).to_have_count(8)
        more = page.get_by_role('button', name='显示更多', exact=False)
        expect(more).to_be_visible()
        with page.expect_response(lambda r: '/model-identities?' in r.url and parse_qs(urlparse(r.url).query).get('page') == ['1']) as resp:
            more.focus()
            more.press('Enter')
        assert resp.value.ok
        expect(page.get_by_role('option').nth(8)).to_be_visible()
        checks.append('Directory suggestions paginate via keyboard without exceeding the API page-size limit')
        picker.fill('Atlas')
        page.get_by_role('option').filter(has_text=f['atlas']['displayName']).click()
        expect(page.get_by_role('button', name='移除关联', exact=True)).to_be_visible()
        page.locator('#sub-text-content').fill('演示草稿，仅验证模型选择与提交接口。')
        page.locator('#sub-run-model').fill('演示模型Atlas4.1Flash')
        page.locator('#sub-run-provider').fill('演示 API 来源')
        page.locator('#sub-run-harness').fill('示例 Agent')
        page.locator('#sub-run-version').fill('1.0')
        page.locator('#sub-run-duration').fill('0')
        page.locator('#sub-run-tokens').fill('0')
        with page.expect_response(lambda r: r.request.method == 'POST' and r.url.endswith('/submissions')) as response:
            page.get_by_role('button', name='提交作品', exact=True).click()
        assert response.value.ok, response.value.status
        body = response.value.request.post_data_json
        assert body['modelIdentityId'] == f['atlas']['id']
        assert body['run']['model'] == '演示模型Atlas4.1Flash'
        created = response.value.json()
        assert created['modelIdentity']['id'] == f['atlas']['id']
        checks.append('Directory selection sends the canonical ID while preserving the original declared name')
        page.get_by_role('button', name='新建作品', exact=True).click()
        if page.get_by_role('button', name='确认重置', exact=True).is_visible():
            page.get_by_role('button', name='确认重置', exact=True).click()
        expect(picker).to_be_visible()
        picker.fill('Atlas')
        page.get_by_role('option').filter(has_text=f['atlas']['displayName']).click()
        path2 = '/versions/' + f['versions'][1]['id'] + '/submit'
        page.evaluate('(path)=>{void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)}', path2)
        page.get_by_role('button', name='放弃并离开', exact=True).click()
        expect(page).to_have_url(UI + path2)
        expect(picker).to_be_visible()
        expect(picker).to_have_value('')
        expect(page.get_by_role('button', name='移除关联', exact=True)).not_to_be_visible()
        expect(page.locator('#sub-run-model')).to_have_value('')
        checks.append('Changing benchmark prompts for unsaved edits and resets the selected identity and declarations')
        picker.fill('synthetic-no-such-model-unknown')
        expect(page.locator('.model-picker')).to_contain_text('未找到')
        expect(page.get_by_role('button', name='提交作品', exact=True)).to_be_enabled()
        checks.append('Unknown free-text declarations remain supported when the directory has no match')
        assert not errors, errors
        browser.close()
    report = {'passed': True, 'synthetic': True, 'checks': checks, 'consoleErrors': errors}
    (WORK / 'browser-upload-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False))


if __name__ == '__main__':
    main()
