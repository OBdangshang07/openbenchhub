"""Frontend polish acceptance: suite form guards, idempotent create key, 429 hint, pickLatest tie-break.

Runs against the isolated smoke stack only (API 18082 / openbenchhub_test, UI 5176).
Verifies the smoke container label and test database before any write, reusing
frontend/tests/browser_review.py fixtures. No writes to the business database.
"""
from datetime import datetime, timezone
import importlib.util
import json
import re
import subprocess
import uuid

from playwright.sync_api import sync_playwright, expect

ROOT = __import__('pathlib').Path(__file__).resolve().parents[2]
OUT = ROOT / '.runtime/polish-20260924/browser'
OUT.mkdir(parents=True, exist_ok=True)
UI = 'http://localhost:5176'


def main():
    spec = importlib.util.spec_from_file_location('browser_review', ROOT / 'frontend/tests/browser_review.py')
    helper = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(helper)
    helper.AUDIT, helper.UI = OUT, UI
    f = helper.fixtures()  # Refuses to write outside the labelled smoke test database.
    api = helper.api
    author = f['author']
    token = author['accessToken']

    checks, errors = [], []

    # Dedicated draft suite fixture owned by the author account.
    vid = f['versions']['MATH']['id']
    suite = api('/api/v1/suites', 'POST', {
        'slug': 'polish-form-' + uuid.uuid4().hex[:8], 'number': '1.0.0',
        'title': '表单验收专用草稿基准集', 'minimumRuns': 3,
        'members': [{'versionId': vid, 'weight': 1}],
    }, token)
    suite_id = suite['id']

    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width': 1280, 'height': 960}, permissions=['clipboard-read', 'clipboard-write'])
        page.on('pageerror', lambda error: errors.append(str(error)))
        page.goto(UI + '/login')
        page.get_by_label('账户名', exact=True).fill(author['user']['login'])
        page.get_by_label('密码', exact=True).fill(author['password'])
        page.get_by_role('button', name='登录', exact=True).click()
        expect(page).to_have_url(UI + '/me')

        def go(path):
            page.evaluate('(path) => document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)', path)
            expect(page).to_have_url(UI + path)

        # ---- 1. 429 Retry-After：登录被限流时提示具体等待秒数，不自动重发 ----
        seen_login_attempts = []
        def limited(route):
            seen_login_attempts.append(1)
            route.fulfill(status=429, content_type='application/json', headers={'Retry-After': '42'},
                          body=json.dumps({'code': 'RATE_LIMITED', 'message': 'Too many requests', 'requestId': 'polish-429'}))
        page.route('**/api/v1/auth/login', limited)
        go('/login')
        page.get_by_label('账户名', exact=True).fill(author['user']['login'])
        page.get_by_label('密码', exact=True).fill(author['password'])
        page.get_by_role('button', name='登录', exact=True).click()
        expect(page.get_by_text(re.compile('42 秒'), exact=False).first).to_be_visible()
        page.wait_for_timeout(300)
        assert len(seen_login_attempts) == 1, '限流后不得自动重发'
        page.unroute('**/api/v1/auth/login', limited)
        checks.append('429 shows Retry-After seconds (42s) and never auto-retries the write')

        # ---- 2. SuiteEdit：草稿保存先做基本校验（不发请求） ----
        go('/new/suite')
        name_input = page.get_by_label('名称', exact=True)
        expect(name_input).to_be_visible()
        page.get_by_role('button', name='保存草稿', exact=True).click()
        expect(page.get_by_text('请填写基准集名称。', exact=True)).to_be_visible()
        checks.append('Suite draft save validates required fields before any request')

        # ---- 3. 未保存离开提醒：BDialog 拦截、可继续编辑、可放弃 ----
        name_input.fill('未保存的基准集标题')
        page.evaluate('() => { void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push("/suites"); }')
        dialog = page.get_by_role('dialog', name='离开未保存的编辑')
        expect(dialog).to_be_visible()
        dialog.get_by_role('button', name='继续编辑', exact=True).click()
        expect(page).to_have_url(UI + '/new/suite')
        page.evaluate('() => { void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push("/suites"); }')
        page.get_by_role('dialog', name='离开未保存的编辑').get_by_role('button', name='放弃并离开', exact=True).click()
        expect(page).to_have_url(UI + '/suites')
        checks.append('Unsaved-change dialog blocks, continues and abandons correctly')

        # ---- 4. 幂等键：断网重试复用同一键；内容改变后换新键 ----
        captured = []
        def capture(route):
            captured.append(route.request.headers.get('idempotency-key'))
            if len(captured) == 1:
                route.abort()  # 首次模拟断网
            else:
                route.continue_()
        page.route('**/api/v1/suites', capture)
        go('/new/suite')
        page.get_by_label('名称', exact=True).fill('幂等键验收基准集')
        page.get_by_label('地址标识', exact=True).fill('polish-idem-' + uuid.uuid4().hex[:8])
        # 通过搜索选择一项已发布测试
        page.get_by_placeholder('输入名称、关键词；留空浏览全部').fill(f['versions']['MATH']['slug'])
        page.get_by_role('button', name='搜索', exact=True).click()
        page.locator('.picker .results .linklike').first.click()
        page.get_by_role('button', name='选择此版本', exact=True).click()
        page.get_by_role('button', name='保存草稿', exact=True).click()
        expect(page.get_by_text(re.compile('暂时无法连接|保存失败|网络'), exact=False).first).to_be_visible()
        page.get_by_role('button', name='保存草稿', exact=True).click()
        expect(page).to_have_url(re.compile(re.escape(UI) + r'/suites/[0-9a-f-]+(/edit)?'))
        assert captured[0] and captured[0] == captured[1], f'断网重试必须复用同一幂等键: {captured}'
        first_key = captured[0]
        checks.append('Offline retry of suite creation reuses the same Idempotency-Key')

        # 保存成功后程序化跳转不得再弹离开提醒（当前已在详情/编辑页，再跳走验证）
        page.evaluate('() => { void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push("/suites"); }')
        page.wait_for_timeout(300)
        assert not page.get_by_role('dialog').count(), '保存成功后的跳转不得触发离开提醒'
        checks.append('Navigation right after a successful save is not blocked by the guard')

        # ---- 5. 同组件路由切换：编辑页 → 新建页，表单完整重置 ----
        go('/suites/' + suite_id + '/edit')
        expect(page.get_by_label('名称', exact=True)).to_have_value('表单验收专用草稿基准集')
        go('/new/suite')
        expect(page.get_by_label('名称', exact=True)).to_have_value('')
        expect(page.get_by_label('版本号', exact=True)).to_have_value('1.0.0')
        checks.append('Same-component route change edit->create resets title/number/revision state')
        browser.close()

    # ---- 6. pickLatest 发布时间并列：取 id 字典序较大者（隔离测试库，事后还原） ----
    slug = f['versions']['WRITING']['slug']
    versions = api('/api/v1/benchmarks/' + slug + '/versions')
    published = [v for v in versions if v['status'] == 'PUBLISHED']
    if len(published) < 2:
        v = api('/api/v1/benchmarks/' + slug + '/versions', 'POST',
                {'number': '1.0.1', 'spec': f['versions']['WRITING']['spec']}, token)
        api('/api/v1/versions/' + v['id'] + '/request-review', 'POST', token=token)
        api('/api/v1/admin/versions/' + v['id'] + '/review', 'POST',
            {'approve': True, 'note': 'Synthetic equal-publication-time browser fixture'}, f['admin']['accessToken'])
        published = [v for v in api('/api/v1/benchmarks/' + slug + '/versions') if v['status'] == 'PUBLISHED']
    assert len(published) >= 2
    if len(published) >= 2:
        same = '2026-01-01 00:00:00'
        originals = {v['id']: v['publishedAt'] for v in published}
        expect_latest = max(published, key=lambda v: v['id'])
        stmts = '; '.join(f"UPDATE benchmark_versions SET published_at='{same}' WHERE id='{i}'" for i in originals)
        subprocess.run(['docker', 'compose', 'exec', '-T', 'test-db', 'sh', '-c',
                        'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" "$MYSQL_DATABASE"'],
                       cwd=ROOT, input=stmts, text=True, check=True, capture_output=True)
        try:
            with sync_playwright() as p:
                browser = p.chromium.launch()
                page = browser.new_page(viewport={'width': 1280, 'height': 960})
                page.on('pageerror', lambda error: errors.append(str(error)))
                page.goto(UI + '/b/' + slug)
                expect(page.locator('main')).to_contain_text('v' + expect_latest['number'] + ' · 当前发布')
                browser.close()
            checks.append('pickLatest matches backend tie-break: equal publishedAt picks lexicographically larger id')
        finally:
            restore = '; '.join(
                f"UPDATE benchmark_versions SET published_at='{orig.replace('T', ' ').replace('Z', '')}' WHERE id='{i}'"
                for i, orig in originals.items() if orig)
            if restore:
                subprocess.run(['docker', 'compose', 'exec', '-T', 'test-db', 'sh', '-c',
                                'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" "$MYSQL_DATABASE"'],
                               cwd=ROOT, input=restore, text=True, check=True, capture_output=True)
    else:
        checks.append('pickLatest tie-break skipped: fixture benchmark has <2 published versions')

    report = {'testedAt': datetime.now(timezone.utc).isoformat(), 'checks': checks, 'pageErrors': errors,
              'api': helper.API, 'ui': UI, 'businessDatabaseModified': False, 'modelCalls': 0}
    (ROOT / 'docs/polish-frontend-extra-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False, indent=2))
    assert not errors


if __name__ == '__main__':
    main()
