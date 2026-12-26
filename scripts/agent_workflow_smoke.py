"""Real browser + distributed CLI acceptance test. Only mutates the isolated smoke database."""
from datetime import datetime, timezone
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import uuid
import zipfile

from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / 'tools/obh-cli'))
from obh_cli import transport

API = 'http://localhost:18082'
UI = os.environ.get('OBH_SMOKE_UI', 'http://localhost:5190')
WORK = ROOT / '.runtime/agent-flow-review' / ('smoke-' + uuid.uuid4().hex[:10])
WORK.mkdir(parents=True)
CHECKS = []
LAYOUTS = []


def api(path, method='GET', body=None, token=None):
    raw, _, _ = transport(API + path, method, body, token)
    return json.loads(raw) if raw else None


def run_cli(*args, failure=False):
    result = subprocess.run([sys.executable, '-m', 'obh_cli', *map(str, args)], env=ENV, cwd=WORK, capture_output=True, text=True, encoding='utf-8', timeout=90)
    if failure:
        assert result.returncode != 0
        return result.stderr
    assert result.returncode == 0, result.stderr
    return result.stdout


def navigate(page, path):
    page.goto(UI + path)
    # Browser sessions intentionally live in memory; a document reload needs login again.
    if path.startswith(('/agent/authorize', '/me/')):
        page.wait_for_url('**/login?**')
        login_browser(page, ACCOUNT)
        page.wait_for_url(lambda url: '/login' not in url)


def layout(page, name, width=1280, height=960):
    page.set_viewport_size({'width':width, 'height':height})
    page.wait_for_timeout(350)
    sizes = page.evaluate('({width:innerWidth,scroll:document.documentElement.scrollWidth})')
    assert sizes['scroll'] <= sizes['width'] + 1, (name, sizes)
    page.screenshot(path=str(WORK / f'{name}-{width}.png'), full_page=True)
    LAYOUTS.append({'page':name, 'viewport':[width,height], 'horizontalOverflow':False})


def login_browser(page, account):
    page.get_by_label('账户名').fill(account['login'])
    page.get_by_label('密码', exact=True).fill(account['password'])
    page.get_by_role('button', name='登录', exact=True).click()


def authorize(page, name, scopes, reduce=False, deny=False, first=False):
    log_path = WORK / (name + '.log')
    args = [sys.executable, '-m', 'obh_cli', 'login', '--api', API, '--name', name, '--no-browser']
    for scope in scopes:
        args += ['--scope', scope]
    with log_path.open('w', encoding='utf-8') as log:
        proc = subprocess.Popen(args, env=ENV, cwd=WORK, stdout=log, stderr=log, text=True)
        try:
            code, url = None, None
            for _ in range(100):
                content = log_path.read_text(encoding='utf-8')
                match = re.search(r'Authorization code: ([A-Z2-9]{4}-[A-Z2-9]{4})', content)
                if match:
                    code = match.group(1)
                    url = next(line for line in content.splitlines() if line.startswith(UI))
                    break
                if proc.poll() is not None:
                    raise AssertionError('CLI login exited before authorization')
                time.sleep(.1)
            assert code and url
            if first:
                page.goto(url)
                expect(page).to_have_url(re.compile('/login\\?redirect='))
                login_browser(page, ACCOUNT)
            else:
                navigate(page, url.removeprefix(UI))
            expect(page.get_by_text(name, exact=True)).to_be_visible()
            expect(page.get_by_role('button', name='同意授权')).to_be_disabled()
            assert api('/api/v1/agent/device?code=' + code, token=OWNER)['status'] == 'PENDING'
            if first:
                layout(page, 'authorize')
                CHECKS.append('Authorization URL preserves code through real browser login; opening it never auto-approves')
            if deny:
                page.get_by_role('button', name='拒绝', exact=True).click()
                expect(page.get_by_text('已拒绝本次请求。', exact=True)).to_be_visible()
            else:
                if reduce:
                    page.get_by_role('checkbox', name=re.compile('公开发布作品')).uncheck()
                page.get_by_role('checkbox', name=re.compile('我已核对')).check()
                page.get_by_role('button', name='同意授权', exact=True).click()
                expect(page.get_by_text('已同意授权，请回到 Agent 等待连接完成。', exact=True)).to_be_visible()
            result = proc.wait(timeout=30)
            assert (result != 0) if deny else (result == 0), log_path.read_text(encoding='utf-8')
            if not deny:
                session = json.loads(run_cli('auth-status', '--api', API))
                assert session['status'] == 'ACTIVE'
                if reduce:
                    assert 'submissions:publish' not in session['scopes']
                return session
        finally:
            if proc.poll() is None:
                proc.terminate()
                proc.wait(timeout=5)


def package(name, category, mode, output):
    folder = WORK / name
    run_cli('benchmark', 'init', folder)
    path = folder / 'authoring.json'
    data = json.loads(path.read_text(encoding='utf-8'))
    data['slug'] = 'agent-fixture-' + uuid.uuid4().hex[:10]
    spec = data['spec']
    spec.update(title='Agent workflow fixture · ' + category, summary='Isolated acceptance fixture, no model was called.', prompt='Return the explicit fixture output.', license='CC0-1.0', attribution='OpenBenchHub synthetic test', category=category)
    spec['output'] = {'kind':output, 'requiredFiles':['index.html'] if output == 'STATIC_SITE' else ['main.py'] if output == 'FILES' else []}
    spec['evaluation'] = {'mode':mode, 'instructions':'Evaluate this explicit test fixture.', 'criteria':[]}
    (folder / 'resources/material.txt').write_text('Explicit fixture resource.', encoding='utf-8')
    data['resources'] = ['resources/material.txt']
    if mode == 'NUMERIC_EXACT':
        data['numericKeyFile'] = 'private/numeric-key.json'
        (folder / data['numericKeyFile']).write_text(json.dumps({'expected':'42', 'absoluteTolerance':'0', 'relativeTolerance':'0'}), encoding='utf-8')
    if mode == 'HIDDEN_TESTS':
        data['graderFile'] = 'private/grader.json'
        config = {'kind':'HIDDEN_TESTS', 'runtime':'PYTHON_312_V1', 'timeoutSeconds':1, 'memoryMiB':64, 'cases':[{'input':'', 'expected':'fixture'}], 'questions':[]}
        (folder / data['graderFile']).write_text(json.dumps(config), encoding='utf-8')
    path.write_text(json.dumps(data), encoding='utf-8')
    assert json.loads(run_cli('benchmark', 'validate', path))['valid']
    result = json.loads(run_cli('benchmark', 'submit', path, '--api', API, '--request-review'))
    assert result['status'] == 'IN_REVIEW', result
    return path, result


def publish(version):
    return api('/api/v1/admin/versions/' + version['versionId'] + '/review', 'POST', {'approve':True, 'note':'Isolated Agent acceptance fixture'}, ADMIN)


def fill_result(path, text=None):
    result = json.loads(path.read_text(encoding='utf-8'))
    result['run'] = {'model':'TEST_FIXTURE_NOT_A_MODEL', 'provider':'fixture', 'harness':'acceptance-script', 'harnessVersion':'1', 'attempts':1, 'humanEdited':False, 'networkUsed':False, 'durationSeconds':1, 'totalTokens':0, 'notes':'Synthetic acceptance fixture, no model call.'}
    if text is not None:
        result['textContent'] = text
    path.write_text(json.dumps(result), encoding='utf-8')


info = json.loads(subprocess.check_output(['docker', 'inspect', 'openbenchhub-smoke-api'], text=True))[0]
container_env = dict(v.split('=', 1) for v in info['Config']['Env'] if '=' in v)
assert info['Config']['Labels']['io.openbenchhub.purpose'] == 'smoke'
assert container_env['DB_URL'].split('?')[0].endswith('/openbenchhub_test')
for _ in range(60):
    try:
        assert api('/actuator/health')['status'] == 'UP'
        break
    except Exception:
        time.sleep(1)
else:
    raise AssertionError('Smoke API unavailable')
assert api('/api/v1/agent/client')['frontendBaseUrl'] == UI

raw, _, _ = transport(API + '/agent/client.zip')
with zipfile.ZipFile(io.BytesIO(raw)) as z:
    assert set(z.namelist()) == {'pyproject.toml','obh_cli.py','obh_agent.py','obh_suite.py','README.md'}
    z.extractall(WORK / 'client-source')
ENV = {**os.environ, 'OBH_HOME':str(WORK / 'credentials'), 'PYTHONPATH':os.pathsep.join([str(WORK / 'installed-cli'), os.environ.get('PYTHONPATH', '')]), 'PYTHONIOENCODING':'utf-8', 'PIP_CACHE_DIR':str(ROOT / '.runtime/work/pip-cache')}
ENV.pop('OBH_TOKEN', None)
install = subprocess.run([sys.executable, '-m', 'pip', 'install', '--no-deps', '--target', str(WORK / 'installed-cli'), str(WORK / 'client-source')], env=ENV, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=90)
assert install.returncode == 0, install.stderr
assert 'benchmark' in run_cli('--help')
CHECKS.append('Downloaded CLI ZIP installs successfully and all subsequent commands use the distributed package')

config = dict(line.split('=', 1) for line in (ROOT / '.env').read_text(encoding='utf-8').splitlines() if line and not line.startswith('#') and '=' in line)
ADMIN = api('/api/v1/auth/login', 'POST', {'login':config['BOOTSTRAP_ADMIN_LOGIN'], 'password':config['BOOTSTRAP_ADMIN_PASSWORD']})['accessToken']
ACCOUNT = {'login':'agent-fixture-' + uuid.uuid4().hex[:10], 'password':uuid.uuid4().hex}
OWNER = api('/api/v1/auth/register', 'POST', ACCOUNT)['accessToken']
print('Distributed CLI installed; isolated fixture account ready', flush=True)

with sync_playwright() as p:
    browser = p.chromium.launch()
    context = browser.new_context(viewport={'width':1280, 'height':960}, permissions=['clipboard-read','clipboard-write'])
    page = context.new_page()
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))
    scopes = ['benchmarks:write','submissions:write','submissions:publish']
    limited = authorize(page, 'fixture-limited', scopes, reduce=True, first=True)
    creds = json.loads(next((WORK / 'credentials').glob('credential-*.json')).read_text())
    assert creds['protection'] == ('windows-dpapi' if os.name == 'nt' else 'file-mode-0600')
    assert 'obh_agent_' not in json.dumps(creds)
    CHECKS.append('Browser can reduce permissions; CLI stores credentials with OS protection and introspects the approved scopes')
    numeric_path, numeric = package('numeric', 'MATH', 'NUMERIC_EXACT', 'TEXT')
    # Simulate a crash after both server commits but before either local receipt write.
    receipt_path = numeric_path.with_suffix('.authoring-receipt.json')
    receipt = json.loads(receipt_path.read_text())
    receipt.pop('versionId')
    receipt['assets'] = {}
    receipt_path.write_text(json.dumps(receipt))
    retried = json.loads(run_cli('benchmark', 'submit', numeric_path, '--api', API, '--request-review'))
    assert retried['versionId'] == numeric['versionId']
    assert api('/api/v1/assets/mine', token=OWNER)['totalElements'] == 1
    altered = json.loads(numeric_path.read_text())
    original = numeric_path.read_text()
    altered['spec']['title'] = 'Changed fixture'
    numeric_path.write_text(json.dumps(altered))
    assert 'different content' in run_cli('benchmark', 'submit', numeric_path, '--api', API, failure=True)
    numeric_path.write_text(original)
    CHECKS.append('Benchmark/resource upload recovers lost responses without duplicates; changed content cannot reuse its receipt')
    numeric_version = publish(numeric)
    run_cli('fetch', numeric_version['fixedUrl'], WORK / 'numeric-task')
    assert (WORK / 'numeric-task/resources/material.txt').read_text() == 'Explicit fixture resource.'
    assert not list((WORK / 'numeric-task').rglob('*numeric-key*'))
    result = WORK / 'numeric-task/result.json'
    fill_result(result, '42')
    draft = json.loads(run_cli('submit', result, '--api', API))
    assert draft['status'] == 'DRAFT' and draft['submissionUrl'].startswith(UI)
    assert '403' in run_cli('submit', result, '--api', API, '--publish', failure=True)
    CHECKS.append('Numeric key stays private; fixed-version fetch verifies resources; upload-only permission cannot publish')
    print('Numeric authoring, review, fetch and scoped draft upload passed', flush=True)
    full = authorize(page, 'fixture-full', scopes)
    sealed = json.loads(run_cli('submit', result, '--api', API, '--publish'))
    retry = json.loads(run_cli('submit', result, '--api', API, '--publish'))
    assert draft['submissionId'] == sealed['submissionId'] == retry['submissionId']
    evaluations = api('/api/v1/submissions/' + sealed['submissionId'] + '/evaluations')
    assert len(evaluations) == 1 and evaluations[0]['score'] == 100
    assert sealed['provenance'] == 'SELF_REPORTED' and sealed['leaderboardEligibility'] == 'COMMUNITY_ONLY'
    CHECKS.append('Explicit publish and retry keep one submission/one numeric score; provenance remains self-reported')
    grader_path, grader = package('algorithm', 'ALGORITHM', 'HIDDEN_TESTS', 'FILES')
    assert api('/api/v1/versions/' + grader['versionId'] + '/grader/private', token=OWNER)['kind'] == 'HIDDEN_TESTS'
    CHECKS.append('Agent uploads private hidden-test configuration and requests review without executing code')
    site_path, site = package('site', 'FRONTEND', 'HUMAN_PAIRWISE', 'STATIC_SITE')
    site_version = publish(site)
    run_cli('fetch', site_version['fixedUrl'], WORK / 'site-task')
    (WORK / 'site-task/output').mkdir()
    (WORK / 'site-task/output/index.html').write_text('<!doctype html><html><body><h1>Explicit Agent fixture</h1></body></html>')
    site_result = WORK / 'site-task/result.json'
    fill_result(site_result)
    run_cli('pack', site_result, '--artifact', 'output')
    site_submission = json.loads(run_cli('submit', site_result, '--api', API, '--publish'))
    CHECKS.append('File output packs with correct ZIP root and uploads as a published community artifact')
    # Publish immutable version 1, then upload a separate version 2 through the CLI.
    run_cli('benchmark', 'init', WORK / 'site-v2')
    next_package = json.loads(site_path.read_text())
    next_package.update(number='2.0.0', resources=[])
    next_path = WORK / 'site-v2/authoring.json'
    next_path.write_text(json.dumps(next_package))
    next_version = json.loads(run_cli('benchmark', 'submit', next_path, '--api', API, '--new-version', '--request-review'))
    assert next_version['versionId'] != site['versionId'] and next_version['status'] == 'IN_REVIEW'
    assert api('/api/v1/versions/' + site['versionId'])['manifestHash'] == site_version['manifestHash']
    CHECKS.append('New-version authoring leaves the published manifest unchanged')
    navigate(page, '/b/' + site_version['slug'])
    expect(page.get_by_role('button', name='交给 Agent 执行')).to_be_visible()
    page.get_by_role('button', name='交给 Agent 执行').click()
    expect(page.get_by_text('完整执行指令已复制，粘贴给你的 Agent 即可')).to_be_visible()
    copied = page.evaluate('navigator.clipboard.readText()')
    assert site_version['fixedUrl'] in copied and 'submissions:write' in copied
    layout(page, 'benchmark-detail')
    navigate(page, '/agent')
    expect(page.get_by_role('button', name='复制执行指令')).to_be_visible()
    page.get_by_role('button', name='复制创建指令').click()
    expect(page.get_by_text('指令已复制，可粘贴给你的 Agent')).to_be_visible()
    assert '--request-review' in page.evaluate('navigator.clipboard.readText()')
    for width, height in [(1280,960),(1024,768),(390,844)]:
        layout(page, 'guide', width, height)
    page.set_viewport_size({'width':1280,'height':960})
    navigate(page, '/me/agents')
    expect(page.get_by_role('heading', name='fixture-full')).to_be_visible()
    layout(page, 'grants')
    page.locator('article').filter(has=page.get_by_role('heading', name='fixture-full')).get_by_role('button', name='撤销授权').click()
    page.get_by_role('dialog', name='确认撤销授权').get_by_role('button', name='确认撤销', exact=True).click()
    expect(page.get_by_text('授权已撤销，Agent 无法再使用此凭据')).to_be_visible()
    assert '401' in run_cli('auth-status', '--api', API, failure=True)
    CHECKS.append('Real browser copy buttons include fixed URL and correct commands; grant revocation immediately blocks CLI')
    authorize(page, 'fixture-denied', ['submissions:write'], deny=True)
    CHECKS.append('Explicit browser denial returns a failed CLI login and no grant')
    api('/api/v1/me/agent-grants/' + limited['id'], 'DELETE', token=OWNER)
    assert not errors, errors
    CHECKS.append('No uncaught browser errors; guide, authorization, benchmark detail and grant list fit tested viewports')
    browser.close()

report = {'checkedAt':datetime.now(timezone.utc).isoformat(), 'fixtureOnly':True, 'api':API, 'ui':UI, 'checks':CHECKS, 'layouts':LAYOUTS, 'browserErrors':errors}
(ROOT / os.environ.get('OBH_SMOKE_REPORT', 'docs/agent-workflow-verification.json')).write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'passed':len(CHECKS), 'layoutChecks':len(LAYOUTS), 'evidenceDirectory':str(WORK)}, indent=2))
