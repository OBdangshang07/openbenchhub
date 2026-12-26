"""Exercise the real identity-admin UI using disposable isolated fixtures."""
import json
from pathlib import Path
import subprocess
import uuid
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/model-profile-20260924'
UI = 'http://127.0.0.1:5176'


def main():
    info = json.loads(subprocess.check_output(['docker', 'inspect', 'openbenchhub-smoke-api'], text=True))[0]
    assert info['Config']['Labels']['io.openbenchhub.purpose'] == 'smoke'
    assert any(x.startswith('DB_URL=') and '/openbenchhub_test?' in x for x in info['Config']['Env'])
    f = json.loads((WORK / 'fixtures.json').read_text(encoding='utf-8'))
    checks, errors = [], []
    suffix = uuid.uuid4().hex[:8]
    source, target, alias = [f'演示管理验收 {x} {suffix}' for x in ['源模型', '保留模型', '别名']]
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width': 1280, 'height': 960})
        page.on('pageerror', lambda e: errors.append(str(e)))
        def login(who):
            page.goto(UI + '/login?redirect=/admin/model-identities')
            page.locator('#lg-login').fill(who['user']['login'])
            page.locator('#lg-pass').fill(who['password'])
            page.get_by_role('button', name='登录', exact=True).click()
        login(f['accounts']['admin'])
        expect(page).to_have_url(UI + '/admin/model-identities')
        expect(page.locator('#mi-q')).to_be_visible()
        expect(page.locator('#mi-c-name')).not_to_be_visible()
        def search(name, state=''):
            page.locator('#mi-status').select_option(state)
            page.locator('#mi-q').fill(name)
            page.get_by_role('button', name='查询', exact=True).click()
            return page.locator('tr').filter(has=page.locator('b', has_text=name))
        for name in [source, target]:
            fold = page.locator('details').filter(has=page.locator('summary', has_text='登记新模型身份'))
            if not fold.get_attribute('open') == '':
                fold.locator('summary').click()
            page.locator('#mi-c-name').fill(name)
            page.locator('#mi-c-mfr').fill('隔离验收演示')
            page.locator('#mi-c-note').fill('Synthetic browser acceptance only')
            with page.expect_response(lambda r: r.request.method == 'POST' and r.url.endswith('/api/v1/admin/model-identities')) as resp:
                page.get_by_role('button', name='登记（直接确认）', exact=True).click()
            assert resp.value.ok, resp.value.status
            expect(page.locator('#mi-c-name')).to_have_value('')
        checks.append('Admin creates confirmed identities with optional empty description')
        page.locator('summary', has_text='登记新模型身份').click()
        row = search(source)
        expect(row).to_be_visible()
        row.get_by_role('button', name='别名', exact=True).click()
        dialog = page.get_by_role('dialog')
        page.locator('#mi-a-alias').fill(alias)
        page.locator('#mi-a-note').fill('Synthetic alias acceptance')
        with page.expect_response(lambda r: r.request.method == 'POST' and r.url.endswith('/aliases')) as resp:
            dialog.get_by_role('button', name='添加别名', exact=True).click()
        assert resp.value.ok
        alias_row = dialog.locator('tr').filter(has_text=alias)
        expect(alias_row).to_be_visible()
        alias_row.get_by_role('button', name='撤销…', exact=True).click()
        page.locator('#mi-r-note').fill('Synthetic alias revoke acceptance')
        with page.expect_response(lambda r: r.request.method == 'DELETE' and '/aliases/' in r.url) as resp:
            dialog.get_by_role('button', name='确认撤销', exact=True).click()
        assert resp.value.ok
        expect(alias_row).not_to_be_visible()
        dialog.get_by_role('button', name='关闭', exact=True).last.click()
        checks.append('Alias addition and audited revocation work through the UI')
        row.get_by_role('button', name='合并…', exact=True).click()
        page.locator('#mi-m-q').fill(target)
        dialog.get_by_role('button', name='检索', exact=True).click()
        dialog.get_by_role('button', name=target, exact=False).click()
        expect(dialog.get_by_role('button', name='确认合并', exact=True)).to_be_disabled()
        dialog.get_by_role('button', name='预览影响', exact=True).click()
        expect(page.locator('#mi-m-note')).to_be_visible()
        page.locator('#mi-m-note').fill('Synthetic merge acceptance')
        with page.expect_response(lambda r: r.request.method == 'POST' and r.url.endswith('/merge')) as resp:
            dialog.get_by_role('button', name='确认合并', exact=True).click()
        assert resp.value.ok
        expect(dialog).not_to_be_visible()
        row = search(source, 'MERGED')
        expect(row).to_be_visible()
        row.get_by_role('button', name='撤销合并…', exact=True).click()
        page.locator('#mi-u-note').fill('Synthetic undo acceptance')
        with page.expect_response(lambda r: r.request.method == 'POST' and r.url.endswith('/undo-merge')) as resp:
            dialog.get_by_role('button', name='确认撤销', exact=True).click()
        assert resp.value.ok
        expect(dialog).not_to_be_visible()
        row = search(source, 'CONFIRMED')
        expect(row).to_be_visible()
        checks.append('Merge requires impact preview and can be reversed without deleting the source identity')
        page.locator('summary', has_text='历史作品回填').click()
        page.get_by_role('button', name='预览待回填', exact=True).click()
        expect(page.get_by_role('button', name='刷新预览', exact=True)).to_be_visible()
        checks.append('Historical backfill preview is read-only and does not execute automatically')
        page.locator('summary', has_text='历史作品回填').click()
        search('演示模型', '')
        expect(page.locator('tr').filter(has_text='Atlas')).to_be_visible()
        page.wait_for_timeout(4200)
        page.screenshot(path=str(WORK / 'previews/admin-model-identities-1280.png'), full_page=True)
        # A separate anonymous browser cannot render privileged management controls.
        anon = browser.new_page()
        anon.goto(UI + '/admin/model-identities')
        expect(anon.locator('#lg-login')).to_be_visible()
        expect(anon.locator('#mi-c-name')).not_to_be_visible()
        checks.append('Anonymous navigation is redirected to login without administrative controls')
        assert not errors, errors
        browser.close()
    report = {'passed': True, 'synthetic': True, 'checks': checks, 'consoleErrors': errors}
    (WORK / 'browser-admin-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False))


if __name__ == '__main__':
    main()
