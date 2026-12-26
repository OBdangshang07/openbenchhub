"""Browser suite-form acceptance: lost responses, conflicts and same-route unsaved edits."""
from datetime import datetime, timezone
import importlib.util
import json
from pathlib import Path
import re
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
    f = helper.fixtures()
    api, owner = helper.api, f['author']['accessToken']
    checks, failures, errors = [], [], []
    suffix = uuid.uuid4().hex[:10]
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width': 1024, 'height': 768})
        page.on('pageerror', lambda error: errors.append(str(error)))
        page.goto(UI + '/login')
        page.get_by_label('账户名', exact=True).fill(f['author']['user']['login'])
        page.get_by_label('密码', exact=True).fill(f['author']['password'])
        page.get_by_role('button', name='登录', exact=True).click()
        expect(page).to_have_url(UI + '/me')

        def go(path):
            # Do not await push: an intentional leave-confirmation keeps its promise pending.
            page.evaluate('(path) => { void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path); }', path)

        go('/new/suite')
        page.get_by_role('button', name='保存草稿', exact=True).click()
        expect(page.locator('.err').first).to_be_visible()
        page.get_by_label('名称', exact=False).first.fill('Browser suite form ' + suffix)
        page.get_by_label('地址标识', exact=False).fill('browser-suite-' + suffix)
        page.get_by_label('搜索已发布基准', exact=False).fill(f['versions']['MATH']['slug'])
        page.get_by_role('button', name='搜索', exact=True).click()
        page.get_by_role('button', name='UI fixture MATH · v1.0.0', exact=True).click()
        page.get_by_role('button', name='选择此版本', exact=True).click()
        count_before = api('/api/v1/me/suites', token=owner)['totalElements']
        requests = []
        pending = []

        def lose_response(route):
            if route.request.method != 'POST':
                route.continue_()
                return
            requests.append((route.request.headers.get('idempotency-key'), route.request.post_data))
            if len(requests) == 1:
                pending.append(route)
            else:
                response = route.fetch()
                route.fulfill(response=response)

        page.route('**/api/v1/suites', lose_response)
        page.get_by_role('button', name='保存草稿', exact=True).click()
        page.wait_for_timeout(200)
        assert len(pending) == 1
        # Exercise the function guard even if a synthetic submit bypasses the disabled button.
        page.locator('form').evaluate('(el) => { el.dispatchEvent(new Event("submit", {bubbles:true,cancelable:true})); el.dispatchEvent(new Event("submit", {bubbles:true,cancelable:true})); }')
        go('/me/suites')
        page.wait_for_timeout(200)
        expect(page).to_have_url(UI + '/new/suite')
        assert len(requests) == 1
        pending[0].fetch()  # Commit on the server, then deliberately lose its response.
        pending[0].abort('failed')
        expect(page.locator('[role=alert]')).to_be_visible()
        page.get_by_role('button', name='保存草稿', exact=True).click()
        page.wait_for_url(re.compile(r'/suites/[0-9a-f-]+$'))
        created_id = page.url.rsplit('/', 1)[1]
        assert len(requests) == 2 and requests[0] == requests[1] and requests[0][0]
        assert api('/api/v1/me/suites', token=owner)['totalElements'] == count_before + 1
        assert page.get_by_role('dialog').count() == 0
        page.unroute('**/api/v1/suites', lose_response)
        checks.append('Draft validates required fields; lost committed response retries identical body/key and creates one suite; successful navigation has no leave warning')
        checks.append('In-flight save blocks navigation and repeated submit events until its response is handled')
        current = api('/api/v1/suites/' + created_id, token=owner)
        second = api('/api/v1/suites', 'POST', dict(current['definition'], slug='second-form-' + suffix, title='Second form fixture'), owner)
        go('/suites/' + created_id + '/edit')
        title = page.get_by_label('名称', exact=False).first
        expect(title).to_have_value('Browser suite form ' + suffix)
        title.fill('Unsaved local change')
        # Another authorized browser changes the revision while the form remains open.
        api('/api/v1/suites/' + created_id, 'PUT', {'definition': dict(current['definition'], title='External updated title'), 'revision': current['revision']}, owner)
        page.get_by_role('button', name='保存草稿', exact=True).click()
        expect(page.locator('[role=alert]')).to_contain_text('冲突')
        expect(title).to_have_value('Unsaved local change')
        checks.append('Real optimistic-concurrency conflict keeps local form content and reports 409 clearly')
        go('/suites/' + second['id'] + '/edit')
        page.wait_for_timeout(400)
        dialog = page.get_by_role('dialog', name='离开未保存的编辑')
        if dialog.count() == 0:
            failures.append('Changing suite ID in the same edit route silently discards unsaved edits')
        else:
            dialog.get_by_role('button', name='继续编辑', exact=True).click()
            expect(title).to_have_value('Unsaved local change')
            expect(page).to_have_url(UI + '/suites/' + created_id + '/edit')
            go('/suites/' + second['id'] + '/edit')
            page.get_by_role('dialog', name='离开未保存的编辑').get_by_role('button', name='放弃并离开', exact=True).click()
            expect(title).to_have_value('Second form fixture')
            checks.append('Same-component route changes protect dirty form; cancel retains edits and explicit discard loads the next suite')
        browser.close()
    report = {'testedAt': datetime.now(timezone.utc).isoformat(), 'checks': checks,
              'failures': failures, 'pageErrors': errors, 'businessDatabaseModified': False}
    (ROOT / 'docs/polish-form-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False, indent=2))
    assert not failures and not errors


if __name__ == '__main__':
    main()
