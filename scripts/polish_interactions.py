"""Real browser acceptance for >100 Agent grants and stale catalog responses."""
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import subprocess
from urllib.parse import parse_qs, urlsplit
import uuid

from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / '.runtime/polish-20260924/browser'
UI = 'http://localhost:5176'


def main():
    spec = importlib.util.spec_from_file_location('browser_review', ROOT / 'frontend/tests/browser_review.py')
    helper = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(helper)
    helper.AUDIT, helper.UI = OUT, UI
    f = helper.fixtures()  # Refuses to write outside the labelled smoke test database.
    api = helper.api
    saved = OUT / 'grant-account.json'
    if saved.exists():
        account = json.loads(saved.read_text(encoding='utf-8'))
        account.update(api('/api/v1/auth/login', 'POST', {'login': account['user']['login'], 'password': account['password']}))
    else:
        password = uuid.uuid4().hex
        account = {**api('/api/v1/auth/register', 'POST', {'login': 'grant-fixture-' + uuid.uuid4().hex[:10], 'password': password}), 'password': password}
        saved.write_text(json.dumps(account), encoding='utf-8')
    owner = account['user']['id']
    other = f['other']['user']['id']
    assert re.fullmatch('[0-9a-f-]{36}', owner) and re.fullmatch('[0-9a-f-]{36}', other)
    rows = []
    for index in range(106):
        expiry = 'DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 DAY)' if index in (100, 101) else 'DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1 DAY)'
        revoked = 'UTC_TIMESTAMP(6)' if index in (102, 103, 104) else 'NULL'
        identity = str(uuid.uuid5(uuid.NAMESPACE_URL, 'obh-polish-grant:' + owner + ':' + str(index)))
        token_hash = hashlib.sha256(identity.encode()).hexdigest()
        rows.append(f"('{identity}','{owner if index < 105 else other}','{token_hash}','Synthetic grant {index:03d}','suites:write',DATE_SUB(UTC_TIMESTAMP(6), INTERVAL {index} SECOND),{expiry},{revoked})")
    sql = ('INSERT INTO agent_grants(id,owner_id,token_hash,client_name,scopes,created_at,expires_at,revoked_at) VALUES '
           + ','.join(rows) + ' ON DUPLICATE KEY UPDATE expires_at=VALUES(expires_at),revoked_at=VALUES(revoked_at);')
    subprocess.run(['docker', 'compose', 'exec', '-T', 'test-db', 'sh', '-c',
                    'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" "$MYSQL_DATABASE"'],
                   cwd=ROOT, input=sql, text=True, check=True, capture_output=True)
    checks, errors = [], []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width': 1024, 'height': 768}, permissions=['clipboard-read', 'clipboard-write'])
        page.on('pageerror', lambda error: errors.append(str(error)))
        page.goto(UI + '/login')
        page.get_by_label('账户名', exact=True).fill(account['user']['login'])
        page.get_by_label('密码', exact=True).fill(account['password'])
        page.get_by_role('button', name='登录', exact=True).click()
        expect(page).to_have_url(UI + '/me')

        def go(path):
            page.evaluate('(path) => document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)', path)
            expect(page).to_have_url(UI + path)

        go('/me/agents')
        expect(page.locator('.grant')).to_have_count(20)
        expect(page.get_by_text('共 105 条', exact=True)).to_be_visible()
        for _ in range(5):
            page.get_by_role('button', name=re.compile('下一页')).click()
        expect(page.locator('.grant')).to_have_count(5)
        expect(page.get_by_role('heading', name='Synthetic grant 104', exact=True)).to_be_visible()
        page.get_by_role('button', name='已过期', exact=True).click()
        expect(page.locator('.grant')).to_have_count(2)
        page.get_by_role('button', name='已撤销', exact=True).click()
        expect(page.locator('.grant')).to_have_count(3)
        page.get_by_role('button', name='有效', exact=True).click()
        expect(page.locator('.grant')).to_have_count(20)
        expect(page.get_by_text('共 100 条', exact=True)).to_be_visible()
        page.screenshot(path=str(OUT / 'grants-100-active-1024.png'), full_page=True)
        page.get_by_role('button', name='撤销授权', exact=True).first.click()
        page.get_by_role('dialog', name='确认撤销授权').get_by_role('button', name='确认撤销', exact=True).click()
        expect(page.get_by_text('共 99 条', exact=True)).to_be_visible()
        page.get_by_role('button', name='撤销全部授权', exact=True).click()
        dialog = page.get_by_role('dialog', name='撤销全部 Agent 授权')
        expect(dialog).to_contain_text('浏览器登录不会被退出')
        dialog.get_by_role('button', name='确认撤销全部', exact=True).click()
        expect(page.get_by_text('此状态下没有授权记录', exact=True)).to_be_visible()
        assert api('/api/v1/me/agent-grants/page?status=ACTIVE', token=account['accessToken'])['totalElements'] == 0
        assert api('/api/v1/me/agent-grants/page?status=REVOKED', token=account['accessToken'])['totalElements'] == 105
        assert api('/api/v1/me/agent-grants/page?status=ACTIVE', token=f['other']['accessToken'])['totalElements'] == 1
        go('/me')
        expect(page.get_by_role('button', name='退出所有设备', exact=True)).to_be_visible()
        checks.append('105 grants: reach oldest page, filter expired/revoked/active, revoke one/all; browser and other owner preserved')

        # Delay an old success/failure until a newer real response is rendered.
        fresh_query = f['versions']['MATH']['slug']
        real_cards = api('/api/v1/benchmarks?q=' + fresh_query)
        assert real_cards['items']
        for fail in (False, True):
            held = []
            marker = 'held-failure' if fail else 'held-success'

            def delay(route):
                if parse_qs(urlsplit(route.request.url).query).get('q') == [marker]:
                    held.append(route)
                else:
                    route.continue_()

            page.route('**/api/v1/benchmarks?**', delay)
            go('/explore?q=' + marker)
            page.wait_for_timeout(200)
            assert held
            go('/explore?q=' + fresh_query)
            expect(page.locator('.cat-card').first).to_contain_text('UI fixture MATH')
            for request in held:
                if fail:
                    request.fulfill(status=500, content_type='application/json', body=json.dumps({'code': 'INTERNAL_ERROR', 'message': 'Controlled old failure'}))
                else:
                    request.fulfill(status=200, content_type='application/json', body=json.dumps({'items': [], 'page': 0, 'size': 24, 'totalElements': 0, 'totalPages': 0}))
            page.wait_for_timeout(300)
            expect(page.locator('.cat-card').first).to_contain_text('UI fixture MATH')
            page.unroute('**/api/v1/benchmarks?**', delay)
        checks.append('An older successful or failed catalog request cannot overwrite a newer real filter response')
        go('/agent#suite')
        expect(page.locator('#suite')).to_be_visible()
        page.get_by_role('button', name='复制基准集指令', exact=True).click()
        copied = page.evaluate('navigator.clipboard.readText()')
        assert '--scope suites:write' in copied and '--scope benchmarks:write' not in copied
        page.get_by_role('checkbox', name=re.compile('同时上传新的测试')).check()
        page.get_by_role('button', name='复制基准集指令', exact=True).click()
        copied = page.evaluate('navigator.clipboard.readText()')
        assert '--scope suites:write --scope benchmarks:write' in copied
        checks.append('Suite guide copies correct independent scopes for existing versus new tests')
        browser.close()
    report = {'testedAt': datetime.now(timezone.utc).isoformat(), 'checks': checks, 'pageErrors': errors,
              'api': helper.API, 'ui': UI, 'businessDatabaseModified': False}
    (ROOT / 'docs/polish-interaction-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False, indent=2))
    assert not errors


if __name__ == '__main__':
    main()
