"""Browser regression for author navigation, private state and saved submission isolation.

Uses only the labelled smoke API/database. No real model runs or business writes.
"""
import asyncio
from datetime import datetime, timezone
import importlib.util
import json
from pathlib import Path
import re
import uuid

from playwright.async_api import async_playwright, expect

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / '.runtime/polish-20260924/browser'
UI = 'http://localhost:5176'


async def main():
    spec = importlib.util.spec_from_file_location('browser_review', ROOT / 'frontend/tests/browser_review.py')
    helper = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(helper)
    helper.AUDIT, helper.UI = OUT, UI
    f = helper.fixtures()  # Asserts the smoke container label and database before writes.
    token = f['author']['accessToken']
    saved = OUT / 'author-guard-fixtures.json'
    if saved.exists():
        drafts = json.loads(saved.read_text(encoding='utf-8'))
    else:
        drafts = []
        for answer in ['1618.03', '2718.28']:
            v = helper.api('/api/v1/benchmarks', 'POST', {
                'slug': 'guard-draft-' + uuid.uuid4().hex[:8], 'number': '1.0.0',
                'spec': f['versions']['MATH']['spec'],
            }, token)
            helper.api('/api/v1/versions/' + v['id'] + '/numeric-key', 'PUT',
                       {'expected': answer, 'absoluteTolerance': '0', 'relativeTolerance': '0'}, token)
            drafts.append(v)
        saved.write_text(json.dumps(drafts), encoding='utf-8')
    checks, errors = [], []
    async with async_playwright() as p:
        browser = await p.chromium.launch()
        page = await browser.new_page(viewport={'width': 1280, 'height': 960})
        page.on('pageerror', lambda error: errors.append(str(error)))
        await page.goto(UI + '/login')
        await page.get_by_label('账户名', exact=True).fill(f['author']['user']['login'])
        await page.get_by_label('密码', exact=True).fill(f['author']['password'])
        await page.get_by_role('button', name='登录', exact=True).click()
        await expect(page).to_have_url(UI + '/me')

        async def navigate(path):
            await page.evaluate('(path) => { void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path); }', path)

        async def go(path):
            await navigate(path)
            await expect(page).to_have_url(UI + path)

        async def check_guard(path, field, dialog_name, stay):
            await go(path)
            await expect(page.locator(field)).to_be_visible()
            # Loading alone must not dirty a form.
            await go('/me')
            await go(path)
            await page.locator(field).fill('Synthetic unsaved content')
            await navigate('/me')
            dialog = page.get_by_role('dialog', name=dialog_name, exact=True)
            await expect(dialog).to_be_visible()
            await dialog.get_by_role('button', name=stay, exact=True).click()
            await expect(page.locator(field)).to_have_value('Synthetic unsaved content')
            await navigate('/me')
            await dialog.get_by_role('button', name='放弃并离开', exact=True).click()
            await expect(page).to_have_url(UI + '/me')
            checks.append(path + ': clean load navigates; dirty cancel preserves content; explicit discard works')

        await check_guard('/new/benchmark', '#spec-title', '离开未保存的编辑', '继续编辑')
        await check_guard('/versions/' + drafts[0]['id'] + '/edit', '#spec-title', '离开未保存的编辑', '继续编辑')
        math_path = '/versions/' + f['versions']['MATH']['id'] + '/submit'
        writing_path = '/versions/' + f['versions']['WRITING']['id'] + '/submit'
        await check_guard(math_path, '#sub-text-content', '离开未提交的作答', '继续填写')

        await go(math_path)
        await page.locator('#sub-text-content').fill('42')
        await page.locator('#sub-run-model').fill('synthetic-previous-model')
        await navigate(writing_path)
        await page.get_by_role('dialog', name='离开未提交的作答').get_by_role('button', name='放弃并离开').click()
        await expect(page).to_have_url(UI + writing_path)
        await expect(page.locator('#sub-text-content')).to_have_value('')
        await expect(page.locator('#sub-run-model')).to_have_value('')
        checks.append('Changing submission benchmark after discard clears answer and run declarations')

        # A successful saved draft is clean, but its receipt belongs only to that benchmark.
        await page.locator('#sub-text-content').fill('Synthetic integration answer, not a model response')
        for field, value in {'model': 'synthetic-fixture', 'provider': 'fixture', 'harness': 'fixture',
                             'version': '1', 'duration': '0', 'tokens': '0'}.items():
            await page.locator('#sub-run-' + field).fill(value)
        await page.get_by_role('button', name='提交作品', exact=True).click()
        await expect(page.get_by_role('button', name='发布作品（公开后不可修改）', exact=True)).to_be_visible()
        await go(math_path)
        await expect(page.locator('#sub-text-content')).to_have_value('')
        await expect(page.get_by_role('button', name='提交作品', exact=True)).to_be_enabled()
        await expect(page.get_by_role('button', name='发布作品（公开后不可修改）', exact=True)).to_have_count(0)
        checks.append('Saved submission receipt/publication action does not carry into another benchmark')

        edit_a = '/versions/' + drafts[0]['id'] + '/edit'
        edit_b = '/versions/' + drafts[1]['id'] + '/edit'
        await go(edit_a)
        await page.get_by_role('button', name=re.compile('评测配置')).click()
        numeric = page.get_by_placeholder('如 42 或 3.14159')
        await numeric.fill('12345')
        await navigate(edit_b)
        await page.get_by_role('dialog', name='离开未保存的编辑').get_by_role('button', name='放弃并离开').click()
        await expect(page).to_have_url(UI + edit_b)
        await page.get_by_role('button', name=re.compile('评测配置')).click()
        await expect(numeric).to_have_value('')
        checks.append('Private numeric answer clears when switching draft versions after discard')

        # Delay A's authorized private response until B's own private response is visible.
        await go(edit_a)
        await page.get_by_role('button', name=re.compile('评测配置')).click()
        started, release = asyncio.Event(), asyncio.Event()
        pattern = '**/api/v1/versions/' + drafts[0]['id'] + '/numeric-key'
        async def delayed(route):
            response = await route.fetch()
            started.set()
            await release.wait()
            await route.fulfill(response=response)
        await page.route(pattern, delayed)
        await page.get_by_role('button', name='查看当前密钥', exact=True).click()
        await asyncio.wait_for(started.wait(), 10)
        await go(edit_b)
        await page.get_by_role('button', name=re.compile('评测配置')).click()
        await page.get_by_role('button', name='查看当前密钥', exact=True).click()
        await expect(page.locator('main')).to_contain_text('2718.28')
        release.set()
        await page.wait_for_timeout(350)
        await expect(page.locator('main')).not_to_contain_text('1618.03')
        await expect(page.locator('main')).to_contain_text('2718.28')
        checks.append('Late private answer from previous draft never replaces the current draft private view')
        await page.unroute(pattern, delayed)

        # Saving locks the whole editor so a later keystroke cannot be marked as saved.
        await numeric.fill('2718.28')
        write_started, write_release = asyncio.Event(), asyncio.Event()
        async def held_write(route):
            response = await route.fetch()
            write_started.set()
            await write_release.wait()
            await route.fulfill(response=response)
        await page.route('**/api/v1/versions/' + drafts[1]['id'] + '/numeric-key', held_write)
        await page.get_by_role('button', name='配置标准答案与容差', exact=True).click()
        await asyncio.wait_for(write_started.wait(), 10)
        await expect(numeric).to_be_disabled()
        await expect(page.get_by_role('button', name='任务定义', exact=True)).to_be_disabled()
        await navigate('/me')
        await page.wait_for_timeout(150)
        await expect(page).to_have_url(UI + edit_b)
        write_release.set()
        await expect(numeric).to_be_enabled()
        await go('/me')
        checks.append('In-flight private save locks all editing and dirty navigation; successful save leaves cleanly')
        await browser.close()
    assert not errors, errors
    report = {'testedAt': datetime.now(timezone.utc).isoformat(), 'checks': checks, 'pageErrors': errors,
              'businessDatabaseModified': False, 'modelCalls': 0, 'ui': UI}
    (ROOT / 'docs/polish-author-guards-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    asyncio.run(main())
