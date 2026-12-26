"""Real API route/layout acceptance, across all Vue route names and four viewports.

Uses the isolated smoke fixtures from browser_review.py. No writes to the business API.
Stores credentials only in the ignored runtime fixture file, never in its public report.
"""
from datetime import datetime, timezone
import importlib.util
import json
import os
from pathlib import Path
import re
import uuid

from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / '.runtime/polish-20260924/browser'
UI = os.environ.get('OBH_SMOKE_UI', 'http://localhost:5176')


def main():
    spec = importlib.util.spec_from_file_location('browser_review', ROOT / 'frontend/tests/browser_review.py')
    helper = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(helper)
    helper.AUDIT, helper.UI = OUT, UI
    OUT.mkdir(parents=True, exist_ok=True)
    f = helper.fixtures()  # Checks Docker smoke label and database before any mutations.
    api = helper.api
    owner, admin = f['author']['accessToken'], f['admin']['accessToken']
    extra_path = OUT / 'route-fixtures.json'
    if extra_path.exists():
        extra = json.loads(extra_path.read_text(encoding='utf-8'))
    else:
        suffix = uuid.uuid4().hex[:10]
        ids = [f['versions'][kind]['id'] for kind in ['MATH', 'WRITING']]
        definition = {'slug': 'route-suite-' + suffix, 'number': '1.0.0',
                      'title': '长标题布局验收 · Synthetic route fixture · ' + '基准集' * 20,
                      'minimumRuns': 3, 'members': [{'versionId': v, 'weight': 1} for v in ids]}
        published = api('/api/v1/suites', 'POST', definition, owner)
        api('/api/v1/suites/' + published['id'] + '/request-review', 'POST', token=owner)
        api('/api/v1/admin/suites/' + published['id'] + '/review', 'POST',
            {'approve': True, 'note': 'Synthetic route fixture'}, admin)
        draft = api('/api/v1/suites', 'POST', dict(definition, slug='route-draft-' + suffix), owner)
        collection = api('/api/v1/collections', 'POST', {'slug': 'route-collection-' + suffix,
                         'title': 'Synthetic collection', 'description': 'Isolated layout fixture', 'versionIds': ids}, owner)
        api('/api/v1/admin/collections/' + collection['id'] + '/publish', 'POST', token=admin)
        version = api('/api/v1/benchmarks', 'POST', {'slug': 'route-draft-' + suffix,
                      'number': '1.0.0', 'spec': f['versions']['WRITING']['spec']}, owner)
        pair_ids = [s['id'] for s in api('/api/v1/versions/' + f['versions']['FRONTEND']['id'] + '/submissions')['items'][:2]]
        extra = {'suite': published['id'], 'suiteDraft': draft['id'], 'collection': collection['id'],
                 'versionDraft': version['id'], 'comparisonIds': pair_ids}
        extra_path.write_text(json.dumps(extra, indent=2), encoding='utf-8')
    math, front = f['versions']['MATH'], f['versions']['FRONTEND']
    dynamic = {
        'benchmark-detail': '/b/' + math['slug'],
        'benchmark-version': '/b/' + math['slug'] + '/v/1.0.0',
        'collection-detail': '/collections/' + extra['collection'],
        'suite-detail': '/suites/' + extra['suite'],
        'suite-edit': '/suites/' + extra['suiteDraft'] + '/edit',
        'submission-detail': '/submissions/' + f['submissions']['MATH']['id'],
        'pairs': '/versions/' + front['id'] + '/pairs',
        'compare': '/versions/' + front['id'] + '/compare?ids=' + ','.join(extra['comparisonIds']),
        'version-edit': '/versions/' + extra['versionDraft'] + '/edit',
        'version-submit': '/versions/' + math['id'] + '/submit',
        'not-found': '/synthetic-missing-page',
    }
    errors, records = [], []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        pages = {}
        for role in ('anonymous', 'author', 'reviewer', 'admin'):
            page = browser.new_page(viewport={'width': 1280, 'height': 960})
            page.on('pageerror', lambda error, role=role: errors.append({'role': role, 'error': str(error)}))
            page.goto(UI + '/login' if role != 'anonymous' else UI + '/explore')
            if role != 'anonymous':
                page.get_by_label('账户名', exact=True).fill(f[role]['user']['login'])
                page.get_by_label('密码', exact=True).fill(f[role]['password'])
                page.get_by_role('button', name='登录', exact=True).click()
                expect(page).to_have_url(UI + '/me')
            pages[role] = page
        routes = pages['anonymous'].evaluate('''() => document.querySelector('#app').__vue_app__.config.globalProperties.$router.getRoutes().map(r => ({name:r.name,path:r.path,meta:r.meta}))''')
        targets = []
        for route in routes:
            name = route['name']
            role = 'admin' if route['meta'].get('requiresAdmin') else 'reviewer' if name in ('me-review-assignments', 'pairs') else 'author' if route['meta'].get('requiresAuth') else 'anonymous'
            path = dynamic.get(name, route['path'])
            assert ':' not in path, ('Missing concrete fixture', name, path)
            targets.append((name, role, path))
        for kind, submission in f['submissions'].items():
            if kind != 'MATH':
                targets.append(('submission-' + kind.lower(), 'anonymous', '/submissions/' + submission['id']))
        snapshots = {'home', 'explore', 'benchmark-detail', 'suite-detail', 'new-suite', 'suite-edit',
                     'me-agents', 'new-benchmark', 'version-submit', 'admin', 'admin-rankings', 'submission-research'}
        for width, height in [(1440, 1080), (1280, 960), (1024, 768), (390, 844)]:
            for page in pages.values():
                page.set_viewport_size({'width': width, 'height': height})
            for name, role, path in targets:
                page = pages[role]
                page.evaluate('(path) => document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)', path)
                page.wait_for_function('(path) => document.querySelector("#app").__vue_app__.config.globalProperties.$router.currentRoute.value.fullPath === path', arg=path, timeout=10000)
                expect(page.locator('main')).to_be_visible()
                page.wait_for_timeout(300)
                page.wait_for_function('''() => ![...document.querySelectorAll('.loading-plate')].some(el=>el.getBoundingClientRect().height>0)''', timeout=15000)
                measurement = page.evaluate('''() => ({width:innerWidth,scrollWidth:document.documentElement.scrollWidth,bodyText:document.querySelector('main').innerText.length})''')
                records.append({'route': name, 'role': role, 'path': path, 'viewport': [width, height], **measurement})
                if name in snapshots:
                    page.screenshot(path=str(OUT / (name + '-' + str(width) + '.png')), full_page=True)
            print(f'Checked {len(targets)} pages at {width}x{height}', flush=True)
        browser.close()
    failures = [r for r in records if r['scrollWidth'] > r['width'] + 1 or r['bodyText'] == 0]
    report = {'testedAt': datetime.now(timezone.utc).isoformat(), 'ui': UI, 'api': helper.API,
              'routeCount': len(routes), 'checks': len(records), 'records': records, 'failures': failures,
              'pageErrors': errors, 'businessDatabaseModified': False, 'modelCalls': 0}
    (ROOT / 'docs/polish-route-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps({'checks': len(records), 'failures': failures, 'pageErrors': errors}, ensure_ascii=False))
    assert not failures and not errors


if __name__ == '__main__':
    main()
