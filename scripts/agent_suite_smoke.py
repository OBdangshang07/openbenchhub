"""Exercise the distributed suite CLI against the labelled, isolated MySQL smoke API.

Creates explicit synthetic fixtures only; never invokes a model or executes uploaded code.
Run after Java verification and scripts/smoke-stack.ps1. Output contains no credentials.
"""
from datetime import datetime, timezone
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import urllib.error
import urllib.request
import uuid
import zipfile

ROOT = Path(__file__).resolve().parents[1]
API = 'http://localhost:18082'


def api(path, method='GET', body=None, token=None, expected=200):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    request = urllib.request.Request(API + path, method=method, headers=headers,
                                    data=None if body is None else json.dumps(body).encode())
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            data, status = response.read(), response.status
    except urllib.error.HTTPError as error:
        with error:
            data, status = error.read(), error.code
    assert status == expected, (method, path, status, data.decode(errors='replace'))
    return json.loads(data) if data else None


def main():
    instance = json.loads(subprocess.check_output(['docker', 'inspect', 'openbenchhub-smoke-api'], text=True))[0]
    environment = dict(item.split('=', 1) for item in instance['Config']['Env'] if '=' in item)
    assert instance['Config']['Labels']['io.openbenchhub.purpose'] == 'smoke'
    assert environment['DB_URL'].split('?')[0].endswith('/openbenchhub_test')
    assert api('/actuator/health')['status'] == 'UP'
    info = api('/api/v1/agent/client')
    assert info['cliVersion'] == '0.4.0' and 'suites:write' in info['scopes']
    work = ROOT / '.runtime/polish-20260924' / ('suite-smoke-' + uuid.uuid4().hex[:10])
    work.mkdir(parents=True)
    checks = []
    with urllib.request.urlopen(API + '/agent/client.zip', timeout=30) as response:
        raw = response.read()
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        assert set(archive.namelist()) == {'pyproject.toml', 'obh_cli.py', 'obh_agent.py', 'obh_suite.py', 'README.md'}
        archive.extractall(work / 'source')
    cli_env = {**os.environ, 'PYTHONUTF8': '1', 'PYTHONIOENCODING': 'utf-8',
               'OBH_HOME': str(work / 'credentials'),
               'PYTHONPATH': os.pathsep.join([str(work / 'installed'), os.environ.get('PYTHONPATH', '')]),
               'PIP_CACHE_DIR': str(ROOT / '.runtime/work/pip-cache')}
    cli_env.pop('OBH_TOKEN', None)
    installed = subprocess.run([sys.executable, '-m', 'pip', 'install', '--no-deps', '--target',
                                str(work / 'installed'), str(work / 'source')],
                               env=cli_env, capture_output=True, text=True, encoding='utf-8', timeout=120)
    assert installed.returncode == 0, installed.stderr

    def cli(*args, token=None, fail=False, raw_output=False):
        env = dict(cli_env)
        if token:
            env['OBH_TOKEN'] = token
        result = subprocess.run([sys.executable, '-m', 'obh_cli', *map(str, args)], cwd=work,
                                env=env, capture_output=True, text=True, encoding='utf-8', timeout=60)
        if fail:
            assert result.returncode != 0, result.stdout
            return result.stderr
        assert result.returncode == 0, result.stderr
        return result.stdout if raw_output else json.loads(result.stdout)

    assert 'suite' in cli('--help', raw_output=True)
    checks.append('HTTP-distributed CLI 0.3 installs and supplies suite commands')
    admin = api('/api/v1/auth/login', 'POST', {
        'login': environment['BOOTSTRAP_ADMIN_LOGIN'],
        'password': environment['BOOTSTRAP_ADMIN_PASSWORD']})['accessToken']
    account = {'login': 'suite-fixture-' + uuid.uuid4().hex[:10], 'password': uuid.uuid4().hex}
    owner = api('/api/v1/auth/register', 'POST', account, expected=201)['accessToken']

    def grant(scopes):
        device = api('/api/v1/agent/device', 'POST', {
            'clientName': 'Synthetic suite acceptance', 'scopes': scopes, 'tokenHours': 1}, expected=201)
        api('/api/v1/agent/device/decision', 'POST', {
            'userCode': device['userCode'], 'approve': True, 'scopes': scopes}, owner)
        result = api('/api/v1/agent/device/token', 'POST', {'deviceCode': device['deviceCode']})
        assert result['status'] == 'AUTHORIZED'
        return result['accessToken']

    dual = grant(['suites:write', 'benchmarks:write'])
    suite_only = grant(['suites:write'])

    def write(path, data):
        path.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding='utf-8')

    def child(folder):
        cli('benchmark', 'init', folder, raw_output=True)
        path = folder / 'authoring.json'
        data = json.loads(path.read_text(encoding='utf-8'))
        data['slug'] = 'suite-test-' + uuid.uuid4().hex[:10]
        data['spec'].update(title='Synthetic suite fixture', summary='Isolated test. No model called.',
                            prompt='Return 42.', category='MATH', license='CC0-1.0',
                            attribution='OpenBenchHub acceptance fixture')
        data['spec']['output'] = {'kind': 'TEXT', 'requiredFiles': []}
        data['spec']['evaluation'] = {'mode': 'NUMERIC_EXACT', 'instructions': 'Exact answer.', 'criteria': []}
        data['resources'] = []
        data['numericKeyFile'] = 'private/numeric-key.json'
        write(folder / data['numericKeyFile'], {'expected': '42', 'absoluteTolerance': '0', 'relativeTolerance': '0'})
        write(path, data)
        return path

    def review(kind, identity, approve=True):
        return api('/api/v1/admin/' + kind + '/' + identity + '/review', 'POST',
                   {'approve': approve, 'note': 'Synthetic fixture review'}, admin)

    local_dir = work / 'new-tests'
    cli('suite', 'init', local_dir, raw_output=True)
    package_path = local_dir / 'suite.json'
    package = json.loads(package_path.read_text(encoding='utf-8'))
    package.update(slug='suite-fixture-' + uuid.uuid4().hex[:10], title='Synthetic two-stage suite', members=[])
    for name in ('first', 'second'):
        child(local_dir / name)
        package['members'].append({'authoringFile': name + '/authoring.json', 'weight': 1})
    write(package_path, package)
    assert cli('suite', 'validate', package_path)['valid']
    assert 'benchmarks:write' in cli('suite', 'submit', package_path, '--api', API, token=suite_only, fail=True)
    assert api('/api/v1/me/suites', token=owner)['totalElements'] == 0
    assert not package_path.with_suffix('.suite-receipt.json').exists()
    checks.append('Suites-only authorization cannot upload new member benchmarks or create partial receipts')
    waiting = cli('suite', 'submit', package_path, '--api', API, '--request-review', token=dual)
    assert waiting['status'] == 'WAITING_FOR_BENCHMARK_REVIEW' and waiting['suiteId'] is None
    ids = [member['versionId'] for member in waiting['members']]
    assert all(member['status'] == 'IN_REVIEW' for member in waiting['members'])
    review('versions', ids[0])
    partial = cli('suite', 'status', package_path, '--api', API, token=suite_only)
    assert partial['status'] == 'WAITING_FOR_BENCHMARK_REVIEW'
    review('versions', ids[1], False)
    rejected = cli('suite', 'submit', package_path, '--api', API, '--request-review', token=dual)
    assert rejected['status'] == 'BLOCKED_BY_BENCHMARKS'
    assert api('/api/v1/versions/' + ids[1], token=owner)['status'] == 'REJECTED'
    corrected = api('/api/v1/versions/' + ids[1], token=owner)
    corrected['spec']['prompt'] = 'Return the integer 42 as plain text.'
    api('/api/v1/versions/' + ids[1], 'PUT', {'spec': corrected['spec'], 'expectedRevision': corrected['revision']}, owner)
    # Editing the task invalidates its private scoring configuration by design.
    api('/api/v1/versions/' + ids[1] + '/numeric-key', 'PUT',
        {'expected': '42', 'absoluteTolerance': '0', 'relativeTolerance': '0'}, owner)
    api('/api/v1/versions/' + ids[1] + '/request-review', 'POST', token=owner)
    review('versions', ids[1])
    ready = cli('suite', 'status', package_path, '--api', API, token=suite_only)
    assert ready['status'] == 'READY_TO_CREATE' and ready['suiteId'] is None
    assert api('/api/v1/me/suites', token=owner)['totalElements'] == 0
    checks.append('New tests wait individually; rejection blocks resubmission; reviewed correction resumes; status never creates')
    created = cli('suite', 'submit', package_path, '--api', API, '--request-review', token=dual)
    suite_id = created['suiteId']
    assert created['status'] == 'IN_REVIEW'
    api('/api/v1/suites/' + suite_id, expected=404)
    receipt_path = package_path.with_suffix('.suite-receipt.json')
    receipt = json.loads(receipt_path.read_text(encoding='utf-8'))
    receipt.pop('suiteId')
    write(receipt_path, receipt)
    recovered = cli('suite', 'submit', package_path, '--api', API, '--request-review', token=dual)
    assert recovered['suiteId'] == suite_id and api('/api/v1/me/suites', token=owner)['totalElements'] == 1
    review('suites', suite_id, False)
    assert cli('suite', 'submit', package_path, '--api', API, '--request-review', token=dual)['status'] == 'REJECTED'
    api('/api/v1/suites/' + suite_id, expected=404)
    # Same definition revision explicitly acknowledged by its author; suite approval is independent.
    current = api('/api/v1/suites/' + suite_id, token=owner)
    api('/api/v1/suites/' + suite_id, 'PUT', {'definition': current['definition'], 'revision': current['revision']}, owner)
    api('/api/v1/suites/' + suite_id + '/request-review', 'POST', token=owner)
    review('suites', suite_id)
    assert cli('suite', 'status', package_path, '--api', API, token=suite_only)['status'] == 'PUBLISHED'
    assert api('/api/v1/suites/' + suite_id)['status'] == 'PUBLISHED'
    checks.append('Lost suite receipt recovers one ID; drafts remain private; rejected suite needs independent author action and review')
    existing_dir = work / 'existing-tests'
    cli('suite', 'init', existing_dir, raw_output=True)
    existing_path = existing_dir / 'suite.json'
    existing = dict(package, slug='existing-fixture-' + uuid.uuid4().hex[:10], members=[
        {'versionId': ids[0], 'weight': 2},
        {'url': api('/api/v1/versions/' + ids[1])['fixedUrl'], 'weight': 1}])
    write(existing_path, existing)
    existing_result = cli('suite', 'submit', existing_path, '--api', API, '--request-review', token=suite_only)
    assert existing_result['status'] == 'IN_REVIEW'
    assert cli('suite', 'submit', existing_path, '--api', API, '--request-review', token=suite_only)['suiteId'] == existing_result['suiteId']
    assert api('/api/v1/me/suites', token=owner)['totalElements'] == 2
    api('/api/v1/me/agent-grants', 'DELETE', token=owner, expected=204)
    assert '401' in cli('suite', 'status', existing_path, '--api', API, token=suite_only, fail=True)
    renewed = grant(['suites:write'])
    assert cli('suite', 'status', existing_path, '--api', API, token=renewed)['suiteId'] == existing_result['suiteId']
    assert api('/api/v1/auth/me', token=owner)
    checks.append('Existing version ID/fixed URL suite needs only suites:write; revocation and same-account renewal preserve receipts/browser')
    report = {'testedAt': datetime.now(timezone.utc).isoformat(), 'api': API, 'checks': checks,
              'passed': len(checks), 'modelCalls': 0, 'businessDatabaseModified': False, 'workDirectory': str(work)}
    write(work / 'result.json', report)
    write(ROOT / 'docs/agent-suite-live-verification.json', report)
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
