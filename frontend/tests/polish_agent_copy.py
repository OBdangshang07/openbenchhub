"""Copy-check all three Agent instruction types from the live smoke UI (read-only page actions)."""
from datetime import datetime, timezone
import importlib.util
import json
import re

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
    f = helper.fixtures()  # smoke label + openbenchhub_test verified inside
    slug = f['versions']['MATH']['slug']
    checks, errors = [], []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width': 1280, 'height': 960}, permissions=['clipboard-read', 'clipboard-write'])
        page.on('pageerror', lambda error: errors.append(str(error)))

        # 执行指令：基准详情页复制，必须含该版本固定地址
        page.goto(UI + '/b/' + slug)
        page.get_by_role('button', name='交给 Agent 执行', exact=True).click()
        expect(page.get_by_text('完整执行指令已复制，粘贴给你的 Agent 即可', exact=True)).to_be_visible()
        copied = page.evaluate('navigator.clipboard.readText()')
        fixed = '/b/' + slug + '/versions/'
        assert fixed in copied, 'task instruction must embed the fixed version URL'
        assert '--scope submissions:write' in copied
        assert 'WAITING' not in copied
        checks.append('Benchmark detail copies task instruction with fixed version URL and submissions:write scope')

        # 创建基准指令：/agent#author
        page.goto(UI + '/agent#author')
        expect(page.locator('#author')).to_be_visible()
        page.locator('#author').get_by_role('button', name='复制创建指令', exact=True).click()
        copied = page.evaluate('navigator.clipboard.readText()')
        assert '--scope benchmarks:write' in copied and 'suites:write' not in copied
        assert '待审核状态说成已上架' in copied
        checks.append('Author instruction carries benchmarks:write only and forbids calling review "published"')

        # 选择基准入口指向 /explore
        href = page.get_by_role('link', name='选择基准', exact=True).get_attribute('href')
        assert href == '/explore', href
        checks.append('Agent guide "选择基准" links to /explore')

        # 执行指令（占位版）在 /agent#run
        page.locator('#run').get_by_role('button', name='复制执行指令', exact=True).click()
        copied = page.evaluate('navigator.clipboard.readText()')
        assert '【在此填写基准详情页复制的固定版本链接】' in copied and '--scope submissions:write' in copied
        checks.append('Run instruction placeholder copy keeps fixed-url placeholder and submissions:write')
        browser.close()
    report = {'testedAt': datetime.now(timezone.utc).isoformat(), 'checks': checks, 'pageErrors': errors,
              'ui': UI, 'businessDatabaseModified': False, 'modelCalls': 0}
    (ROOT / 'docs/polish-agent-copy-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False, indent=2))
    assert not errors


if __name__ == '__main__':
    main()
