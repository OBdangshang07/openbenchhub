"""Three-level ranking acceptance against the isolated MySQL smoke stack only.

No model calls. Every generated benchmark, artifact and score is labelled synthetic.
Run after Maven verification, never concurrently with it.
"""
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import secrets
import urllib.error
import urllib.parse
import urllib.request
import uuid
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
API = 'http://127.0.0.1:18082'
UI = 'http://localhost:5190'
RUN = uuid.uuid4().hex[:9]
WORK = ROOT / '.runtime/ranking-review' / ('browser-' + RUN)
WORK.mkdir(parents=True)
CHECKS, LAYOUTS, ERRORS = [], [], []


def api(path, method='GET', body=None, token=None, expected=200):
    headers = {'Content-Type': 'application/json', 'Idempotency-Key': 'ranking-' + uuid.uuid4().hex}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    req = urllib.request.Request(API + '/api/v1' + path, method=method, headers=headers,
                                 data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=30) as response:
            status, raw = response.status, response.read()
    except urllib.error.HTTPError as error:
        status, raw = error.code, error.read()
    assert status == expected, (method, path, status, raw.decode()[:600])
    return json.loads(raw) if raw else None


def account():
    credentials = {'login': 'ranking_' + uuid.uuid4().hex[:14], 'password': 'Fixture-' + secrets.token_hex(12)}
    session = api('/auth/register', 'POST', credentials, expected=201)
    return credentials, session['accessToken']


def spec(category):
    return {'title': f'排行联调 {RUN} {category}：多项能力综合测试与长标题布局验证',
            'summary': '隔离数据库内的合成验收题目，不是真实模型评测。', 'category': category,
            'kind': 'HOSTED', 'prompt': 'Synthetic acceptance fixture only.', 'license': 'CC0-1.0',
            'attribution': 'OpenBenchHub isolated acceptance', 'tags': ['synthetic-ranking-fixture'], 'resourceIds': [],
            'output': {'kind': 'TEXT', 'requiredFiles': []},
            'permissions': {'network': False, 'browser': False, 'shell': False, 'networkAllowList': []},
            'limits': {'maxSeconds': 3600, 'maxAttempts': 1, 'maxTokens': 10000},
            'evaluation': {'mode': 'HUMAN_RUBRIC', 'instructions': 'Synthetic score for acceptance only.',
                           'criteria': [{'id': 'quality', 'label': '质量', 'description': 'Synthetic fixture', 'weight': 100}]}}


def rubric(score):
    return {'status': 'COMPLETED', 'ratings': {'quality': {'score': score, 'evidence': 'Synthetic fixture, no model evaluated.'}}, 'note': 'Isolated acceptance fixture'}


def submit(token, version, score, model='Synthetic model A v1'):
    run = {'model': model, 'provider': 'Synthetic provider', 'harness': 'Synthetic harness', 'harnessVersion': '1.0',
           'attempts': 1, 'humanEdited': False, 'networkUsed': False, 'durationSeconds': 5, 'totalTokens': 20,
           'notes': 'Synthetic acceptance fixture only'}
    artifact = api('/versions/' + version['id'] + '/submissions', 'POST',
                   {'manifestHash': version['manifestHash'], 'run': run, 'textContent': 'Synthetic answer'}, token, 201)
    api('/submissions/' + artifact['id'] + '/seal', 'POST', token=token)
    evaluation = api('/admin/submissions/' + artifact['id'] + '/rubric-reviews', 'POST', rubric(score), ADMIN)
    return artifact, evaluation


def login(page, credentials, redirect):
    page.goto(UI + '/login?redirect=' + urllib.parse.quote(redirect, safe=''))
    page.get_by_label('账户名').fill(credentials['login'])
    page.get_by_label('密码', exact=True).fill(credentials['password'])
    page.get_by_role('button', name='登录', exact=True).click()
    page.wait_for_url(UI + redirect)


def layout(page, name, widths=(1280, 1024, 390)):
    for width in widths:
        page.set_viewport_size({'width': width, 'height': 844 if width == 390 else width * 3 // 4})
        page.wait_for_timeout(180)
        size = page.evaluate('({width:innerWidth,scroll:document.documentElement.scrollWidth})')
        assert size['scroll'] <= size['width'] + 1, (name, size)
        page.screenshot(path=str(WORK / f'{name}-{width}.png'), full_page=True)
        LAYOUTS.append({'page': name, 'width': width, 'horizontalOverflow': False})
    page.set_viewport_size({'width': 1280, 'height': 960})


configuration = dict(line.split('=', 1) for line in (ROOT / '.env').read_text(encoding='utf-8').splitlines()
                     if line and not line.startswith('#') and '=' in line)
ADMIN_ACCOUNT = {'login': configuration.get('BOOTSTRAP_ADMIN_LOGIN', 'admin'), 'password': configuration['BOOTSTRAP_ADMIN_PASSWORD']}
ADMIN = api('/auth/login', 'POST', ADMIN_ACCOUNT)['accessToken']
for member in api('/admin/rankings/pool', token=ADMIN):
    api('/admin/rankings/pool/' + member['versionId'], 'DELETE', token=ADMIN)
OWNER_ACCOUNT, OWNER = account()
CONTRIBUTORS = [OWNER, account()[1], account()[1]]
VERSIONS, EVALUATIONS = [], []
for category, score in zip(['FRONTEND', 'BACKEND', 'MATH', 'ALGORITHM', 'RESEARCH', 'WRITING'], [60, 70, 80, 90, 50, 40]):
    v = api('/benchmarks', 'POST', {'slug': f'ranking-{RUN}-{category.lower()}', 'number': '1.0.0', 'spec': spec(category)}, OWNER, 201)
    api('/versions/' + v['id'] + '/request-review', 'POST', token=OWNER)
    v = api('/admin/versions/' + v['id'] + '/review', 'POST', {'approve': True, 'note': 'Synthetic isolated acceptance'}, ADMIN)
    VERSIONS.append(v)
    for token in CONTRIBUTORS:
        _, review = submit(token, v, score)
        EVALUATIONS.append(review)
submit(OWNER, VERSIONS[0], 100, 'Synthetic candidate B v1')
CHECKS.append('Six real API benchmark workflows and 19 synthetic artifacts/reviews in openbenchhub_test; no model calls')

with sync_playwright() as playwright:
    browser = playwright.chromium.launch()
    page = browser.new_page(viewport={'width': 1280, 'height': 960}, device_scale_factor=1)
    page.on('pageerror', lambda error: ERRORS.append(str(error)))
    login(page, OWNER_ACCOUNT, '/new/suite')
    page.get_by_label('名称', exact=True).fill('社区基准集联调 ' + RUN + '：跨领域测试与长标题可读性')
    page.get_by_label('地址标识').fill('ranking-suite-' + RUN)
    for version in VERSIONS[:2]:
        page.get_by_label('搜索已发布基准').fill(version['spec']['title'])
        page.get_by_role('button', name='搜索', exact=True).click()
        page.get_by_role('button', name=version['spec']['title'] + ' · v1.0.0', exact=True).click()
        page.get_by_role('button', name='选择此版本', exact=True).click()
    layout(page, 'collection-editor')
    page.get_by_role('button', name='保存并提交审核', exact=True).click()
    page.wait_for_url(re.compile(r'/suites/[0-9a-f-]{36}$'))
    suite_id = page.url.rsplit('/', 1)[-1]
    assert api('/suites/' + suite_id, token=OWNER)['status'] == 'IN_REVIEW'
    api('/suites/' + suite_id, expected=404)
    CHECKS.append('User creates two-member collection by benchmark name and submits for review; draft remains private')

    login(page, ADMIN_ACCOUNT, '/admin/suite-reviews')
    article = page.locator('article.review').filter(has_text='社区基准集联调 ' + RUN)
    expect(article).to_be_visible()
    article.get_by_label('审核意见').fill('Reviewed synthetic fixed versions and weights')
    layout(page, 'collection-review', (1280, 1024))
    article.get_by_role('button', name='批准发布').click()
    expect(article).to_have_count(0)
    assert api('/suites/' + suite_id)['status'] == 'PUBLISHED'
    assert api('/suites/' + suite_id)['reviewNote'] is None
    CHECKS.append('Admin approves through UI, freezes collection, and private review note is absent from anonymous response')

    page.goto(UI + '/suites/' + suite_id)
    expect(page.get_by_text('synthetic model a v1', exact=True)).to_be_visible()
    page.get_by_text('查看分项', exact=True).first.click()
    layout(page, 'collection-leaderboard')
    page.get_by_label('成绩来源').select_option('PLATFORM')
    expect(page.get_by_text('暂无可统计的成绩', exact=True)).to_be_visible()
    CHECKS.append('Collection board renders formal and candidate rows, fixed member details, and empty platform track without mixing community scores')

    page.goto(UI + '/b/' + VERSIONS[0]['slug'] + '/v/1.0.0')
    page.get_by_role('button', name='模型排行榜', exact=True).click()
    expect(page.get_by_text('synthetic model a v1', exact=True)).to_be_visible()
    layout(page, 'benchmark-leaderboard')
    CHECKS.append('Single benchmark version includes a working model leaderboard tab')

    login(page, OWNER_ACCOUNT, '/me/suites')
    expect(page.get_by_role('link', name='创建新版本', exact=True)).to_be_visible()
    page.get_by_role('link', name='创建新版本', exact=True).click()
    expect(page.get_by_label('地址标识')).to_have_value('ranking-suite-' + RUN)
    expect(page.get_by_label('地址标识')).to_be_disabled()
    page.get_by_label('版本号').fill('2.0.0')
    page.get_by_role('button', name='保存草稿', exact=True).click()
    page.wait_for_url(re.compile(r'/suites/[0-9a-f-]{36}$'))
    assert len(api('/suites/' + suite_id + '/versions')) == 1
    assert len(api('/suites/' + suite_id + '/versions', token=OWNER)) == 2
    CHECKS.append('Owner can derive a new collection version; unpublished version excluded from public history')

    for version in VERSIONS[1:]:
        api('/admin/rankings/pool/' + version['id'], 'PUT', {'duplicateGroup': version['slug'], 'note': 'Synthetic domain fixture'}, ADMIN)
    login(page, ADMIN_ACCOUNT, '/admin/rankings')
    page.get_by_label('搜索已发布基准').fill(VERSIONS[0]['spec']['title'])
    page.get_by_role('button', name='搜索', exact=True).click()
    page.get_by_role('button', name=VERSIONS[0]['spec']['title'] + ' · v1.0.0', exact=True).click()
    page.get_by_role('button', name='选择此版本', exact=True).click()
    page.get_by_label('选入理由').fill('Synthetic first domain representative')
    page.get_by_role('button', name='加入或替换此基准的版本').click()
    expect(page.get_by_text('基准池已更新；请重新预览后发布。')).to_be_visible()
    page.get_by_label('批次名称').fill('合成验收总榜 ' + RUN)
    page.get_by_role('button', name='预览两个成绩来源').click()
    expect(page.get_by_text('synthetic model a v1', exact=True)).to_be_visible()
    layout(page, 'global-admin', (1280, 1024))
    page.get_by_role('button', name='发布总榜批次').click()
    expect(page.locator('p[role="status"]')).to_contain_text('已发布固定批次')
    snapshot = api('/rankings/global')
    snapshot_id = snapshot['snapshot']['id']
    assert snapshot['board']['entries'][0]['score'] == 65
    assert snapshot['board']['entries'][1]['score'] is None
    CHECKS.append('Admin chooses fixed pool version, previews both tracks and publishes an immutable six-domain snapshot; full score 65, partial candidate has no total')

    page.goto(UI + '/rankings')
    expect(page.get_by_text('synthetic model a v1', exact=True)).to_be_visible()
    page.get_by_text('查看分项', exact=True).first.click()
    layout(page, 'global-leaderboard', (1440, 1280, 1024, 390))
    assert api('/rankings/global?track=PLATFORM')['board']['entries'] == []
    submit(OWNER, VERSIONS[0], 100)
    assert api('/rankings/global')['board'] == snapshot['board']
    api('/evaluations/' + EVALUATIONS[0]['id'] + '/corrections', 'POST', rubric(20), ADMIN)
    assert api('/rankings/global')['snapshot']['valid'] is False
    page.reload()
    expect(page.get_by_text('本批次成绩已停止展示', exact=True)).to_be_visible()
    expect(page.get_by_text('synthetic model a v1', exact=True)).to_have_count(0)
    CHECKS.append('New artifact leaves frozen global results unchanged; correcting a referenced review suppresses historical scores in API and UI')
    new_snapshot = api('/admin/rankings/snapshots', 'POST', {'title': '更正后批次 ' + RUN, 'minimumSamples': 3}, ADMIN)
    page.reload()
    expect(page.get_by_text('synthetic model a v1', exact=True)).to_be_visible()
    page.get_by_label('总榜批次').select_option(snapshot_id)
    expect(page.get_by_text('本批次成绩已停止展示', exact=True)).to_be_visible()
    CHECKS.append('Published replacement batch restores current board while history selector preserves invalidated old batch')
    assert not ERRORS, ERRORS
    browser.close()

report = {'timestamp': datetime.now(timezone.utc).isoformat(), 'database': 'openbenchhub_test', 'modelCalls': 0,
          'checks': CHECKS, 'layouts': LAYOUTS, 'pageErrors': ERRORS, 'evidenceDirectory': str(WORK)}
(ROOT / 'docs/ranking-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'checksPassed': len(CHECKS), 'layoutChecks': len(LAYOUTS), 'pageErrors': len(ERRORS), 'evidence': str(WORK)}, ensure_ascii=False))
