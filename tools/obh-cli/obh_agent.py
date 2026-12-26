"""Browser authorization and explicit file transport. Never executes benchmark code."""
from __future__ import annotations

import base64
import ctypes
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import time
import uuid
import webbrowser
import zipfile

import rfc8785
from obh_cli import MAX_FILE, origin, safe_name, transport, write_json

SCOPES = ('submissions:write', 'submissions:publish', 'benchmarks:write', 'suites:write')
PRIVATE_NAMES = {'.env', '.git', '.ssh', 'credentials.json', 'authoring.json', 'numeric-key.json', 'grader.json'}


def api_origin(value):
    from urllib.parse import urlsplit
    p = urlsplit(value)
    origin(value)
    if p.path not in ('', '/') or p.query or p.fragment:
        raise ValueError('--api must be an origin without a path, query or fragment')
    return value.rstrip('/')


def json_request(api, path, method='GET', body=None, token=None, key=None):
    raw, _, _ = transport(api + path, method, body, token, {'Idempotency-Key': key} if key else None)
    return json.loads(raw) if raw else None


def credential_path(api):
    base = os.environ.get('OBH_HOME')
    if not base:
        base = str(Path(os.environ.get('LOCALAPPDATA', Path.home() / '.config')) / 'OpenBenchHub')
    return Path(base).expanduser().resolve() / ('credential-' + hashlib.sha256(api.encode()).hexdigest()[:24] + '.json')


def dpapi(data, decrypt=False):
    class Blob(ctypes.Structure):
        _fields_ = [('length', ctypes.c_ulong), ('data', ctypes.c_void_p)]
    buf = ctypes.create_string_buffer(data)
    source, target = Blob(len(data), ctypes.cast(buf, ctypes.c_void_p)), Blob()
    crypt = ctypes.WinDLL('crypt32', use_last_error=True)
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    kernel.LocalFree.argtypes = [ctypes.c_void_p]
    fn = crypt.CryptUnprotectData if decrypt else crypt.CryptProtectData
    if not fn(ctypes.byref(source), None, None, None, None, 1, ctypes.byref(target)):
        raise ValueError('Windows could not protect or read the credential for this OS account')
    try:
        return ctypes.string_at(target.data, target.length)
    finally:
        kernel.LocalFree(target.data)


def store_credential(api, response):
    path = credential_path(api)
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    raw = response['accessToken'].encode()
    protection = 'windows-dpapi' if os.name == 'nt' else 'file-mode-0600'
    if os.name == 'nt':
        raw = dpapi(raw)
    data = {'api': api, 'protection': protection, 'secret': base64.b64encode(raw).decode(),
            'expiresAt': response['expiresAt'], 'scopes': response['scopes']}
    temporary = path.with_name(path.name + '.tmp-' + uuid.uuid4().hex)
    fd = os.open(temporary, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(fd, 'w', encoding='utf-8') as out:
        json.dump(data, out)
    temporary.replace(path)


def get_token(api):
    api = api_origin(api)
    if os.environ.get('OBH_TOKEN'):
        return os.environ['OBH_TOKEN']
    path = credential_path(api)
    if not path.is_file():
        raise ValueError('Run obh login --api ' + api + ' first')
    if os.name != 'nt' and stat.S_IMODE(path.stat().st_mode) & 0o077:
        raise ValueError('Credential file permissions must be 0600')
    value = json.loads(path.read_text(encoding='utf-8'))
    if value['api'] != api:
        raise ValueError('Stored credential belongs to another API origin')
    if datetime.fromisoformat(value['expiresAt'].replace('Z', '+00:00')) <= datetime.now(timezone.utc):
        raise ValueError('Agent authorization expired; run obh login again')
    raw = base64.b64decode(value['secret'], validate=True)
    if value['protection'] == 'windows-dpapi':
        if os.name != 'nt':
            raise ValueError('This credential belongs to a Windows account; authorize this device separately')
        raw = dpapi(raw, decrypt=True)
    elif value['protection'] != 'file-mode-0600' or os.name == 'nt':
        raise ValueError('Unsupported credential protection')
    return raw.decode()


def login(args):
    api = api_origin(args.api)
    scopes = set(args.scope or ['submissions:write'])
    if 'submissions:publish' in scopes:
        scopes.add('submissions:write')
    result = json_request(api, '/api/v1/agent/device', 'POST',
                          {'clientName': args.name, 'scopes': sorted(scopes), 'tokenHours': args.hours})
    print('Open this address and compare the code with your browser:', flush=True)
    print(result['verificationUriComplete'], flush=True)
    print('Authorization code: ' + result['userCode'], flush=True)
    print('Requested permissions: ' + ', '.join(sorted(scopes)), flush=True)
    if not args.no_browser:
        webbrowser.open(result['verificationUriComplete'])
    deadline = time.monotonic() + 600
    while time.monotonic() < deadline:
        time.sleep(result['intervalSeconds'])
        response = json_request(api, '/api/v1/agent/device/token', 'POST', {'deviceCode': result['deviceCode']})
        if response['status'] in ('PENDING', 'SLOW_DOWN'):
            continue
        if response['status'] != 'AUTHORIZED':
            raise ValueError('Authorization ended: ' + response['status'] + '. Run obh login to start again.')
        store_credential(api, response)
        print(json.dumps({'authorized': True, 'api': api, 'expiresAt': response['expiresAt'], 'scopes': response['scopes']}, indent=2))
        return
    raise ValueError('Authorization timed out; run obh login again')


def auth_status(args):
    api = api_origin(args.api)
    result = json_request(api, '/api/v1/agent/session', token=get_token(api))
    print(json.dumps(result, ensure_ascii=False, indent=2))


def logout(args):
    api = api_origin(args.api)
    json_request(api, '/api/v1/auth/logout', 'POST', token=get_token(api))
    credential_path(api).unlink(missing_ok=True)
    print('Agent authorization revoked. If OBH_TOKEN was set, clear it from your environment.')


def read_json(path):
    if path.stat().st_size > 1024 * 1024:
        raise ValueError('JSON file exceeds 1 MiB: ' + path.name)
    value = json.loads(path.read_text(encoding='utf-8-sig'))
    if not isinstance(value, dict):
        raise ValueError('Expected a JSON object: ' + path.name)
    return value


def local_path(root, relative):
    if not isinstance(relative, str) or not relative or Path(relative).is_absolute() or '\\' in relative or '..' in Path(relative).parts:
        raise ValueError('Use a relative path within the package: ' + str(relative))
    candidate = root / relative
    for part in [candidate, *candidate.parents]:
        if part == root:
            break
        if part.is_symlink() or (part.exists() and getattr(part.lstat(), 'st_file_attributes', 0) & 0x400):
            raise ValueError('Symlinks and directory junctions are not accepted: ' + relative)
    target = candidate.resolve()
    if not target.is_relative_to(root):
        raise ValueError('File must stay inside the package')
    if not target.exists():
        raise ValueError('Missing package file: ' + relative)
    return target


def zip_entries(data):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        if len(entries) > 256 or sum(e.file_size for e in entries) > 50 * 1024 * 1024:
            raise ValueError('ZIP exceeds 256 entries or 50 MiB expanded size')
        names = set()
        for e in entries:
            name = e.filename.rstrip('/')
            if not name or name.startswith('/') or '\\' in name or any(p in ('', '.', '..') for p in name.split('/')) or ':' in name:
                raise ValueError('Unsafe ZIP path')
            if name.lower() in names or stat.S_ISLNK(e.external_attr >> 16) or e.flag_bits & 1:
                raise ValueError('ZIP contains duplicate paths, symlinks or encrypted entries')
            names.add(name.lower())
        return {e.filename: archive.read(e) for e in entries if not e.is_dir()}


def uploadable(path):
    safe_name(path.name)
    if path.suffix not in ('.zip', '.html', '.txt', '.md', '.json', '.png', '.jpg', '.jpeg', '.pdf', '.csv'):
        raise ValueError('Unsupported file type; put source files in a ZIP')
    if not 0 < path.stat().st_size <= MAX_FILE:
        raise ValueError('Files must be nonempty and at most 50 MiB')
    data = path.read_bytes()
    if path.suffix == '.zip':
        zip_entries(data)
    return data


def pack(args):
    result_path = Path(args.result).resolve()
    result = read_json(result_path)
    if result.get('schema') != 'openbenchhub/result/v1':
        raise ValueError('Use the result.json produced by obh fetch')
    if result_path.with_suffix('.submission-receipt.json').exists():
        raise ValueError('This result already has an upload receipt; use a new result file for changed output')
    root = result_path.parent
    artifact = local_path(root, args.artifact)
    def check_name(path):
        if any(p.lower() in PRIVATE_NAMES or p.lower().startswith('.env.') or p.lower().endswith(('.pem', '.key', '-receipt.json')) for p in path.parts):
            raise ValueError('Exclude credentials, private authoring files and receipts from artifacts: ' + str(path))
    check_name(Path(args.artifact))
    if artifact.is_dir():
        if artifact == root:
            raise ValueError('Choose a dedicated output directory, not the entire task workspace')
        entries = sorted(artifact.rglob('*'))
        for path in entries:
            local_path(root, path.relative_to(root).as_posix())
            check_name(path.relative_to(artifact))
        files = [p for p in entries if not p.is_dir()]
        if not files or len(files) > 256 or sum(p.stat().st_size for p in files) > 50 * 1024 * 1024:
            raise ValueError('Output directory must contain 1–256 files and at most 50 MiB')
        output = root / ('artifact-' + uuid.uuid4().hex[:12] + '.zip')
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, 'w', zipfile.ZIP_DEFLATED) as archive:
            for path in files:
                local_path(root, path.relative_to(root).as_posix())
                relative = path.relative_to(artifact)
                check_name(relative)
                archive.writestr(relative.as_posix(), path.read_bytes())
        if buffer.tell() > MAX_FILE:
            raise ValueError('Packed output exceeds 50 MiB')
        output.write_bytes(buffer.getvalue())
        artifact = output
    data = uploadable(artifact)
    if artifact.suffix == '.zip':
        for name in zip_entries(data):
            check_name(Path(name))
    manifest_path = root / 'benchmark.json'
    if manifest_path.exists():
        manifest = read_json(manifest_path)
        if manifest.get('versionId') != result.get('versionId'):
            raise ValueError('Output template does not match the fetched benchmark')
        required = manifest['spec']['output']['requiredFiles']
        names = set(zip_entries(data)) if artifact.suffix == '.zip' else {artifact.name}
        if not set(required).issubset(names):
            raise ValueError('Missing required output files: ' + ', '.join(sorted(set(required) - names)))
    result.pop('textContent', None)
    result['artifactPath'] = artifact.relative_to(root).as_posix()
    write_json(result_path, result)
    print(json.dumps({'result': str(result_path), 'artifactPath': result['artifactPath'], 'bytes': len(data)}, indent=2))


def benchmark_init(args):
    root = Path(args.directory).resolve()
    if root.exists():
        raise ValueError('Choose a new directory to avoid overwriting files')
    spec = {'title': '', 'summary': '', 'category': 'WRITING', 'kind': 'HOSTED', 'prompt': '', 'license': '', 'attribution': '',
            'sourceUrl': None, 'sourceRevision': None, 'tags': [], 'resourceIds': [],
            'output': {'kind': 'TEXT', 'requiredFiles': []},
            'permissions': {'network': False, 'browser': False, 'shell': False, 'networkAllowList': []},
            'limits': {'maxSeconds': 3600, 'maxAttempts': 1, 'maxTokens': 100000},
            'evaluation': {'mode': 'HUMAN_RUBRIC', 'instructions': '按任务要求与评分标准评价作品。', 'criteria': [{'id': 'quality', 'label': '整体质量', 'description': '根据任务要求，综合评价完成度、正确性与表达质量。', 'weight': 100}]}}
    root.mkdir(parents=True)
    (root / 'resources').mkdir()
    (root / 'private').mkdir()
    write_json(root / 'authoring.json', {'schema': 'openbenchhub/authoring/v1', 'slug': '', 'number': '1.0.0', 'spec': spec,
                                        'resources': [], 'numericKeyFile': None, 'graderFile': None})
    (root / '.gitignore').write_text('private/\n*.authoring-receipt.json\n', encoding='utf-8')
    print('Created ' + str(root / 'authoring.json') + '. Fill title, category and prompt; other settings are optional. Only explicitly listed resources are uploaded publicly.')


def validate_authoring(path):
    package = read_json(path)
    allowed = {'schema', 'slug', 'number', 'spec', 'resources', 'numericKeyFile', 'graderFile', 'imageKeyFile'}
    if set(package) - allowed or package.get('schema') != 'openbenchhub/authoring/v1':
        raise ValueError('Unsupported authoring schema or unexpected package fields')
    if package.get('slug') in (None, ''):
        package['slug'] = None
    elif not isinstance(package['slug'], str) or len(package['slug']) > 80 or not re.fullmatch(r'[a-z0-9]+(?:-[a-z0-9]+)*', package['slug']):
        raise ValueError('Optional slug must use lowercase letters/digits separated by hyphens, up to 80 characters')
    if package.get('number') in (None, ''):
        package['number'] = '1.0.0'
    if not isinstance(package['number'], str) or len(package['number']) > 40 or not re.fullmatch(r'(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)', package['number']):
        raise ValueError('Version must be a semantic version such as 1.0.0')
    spec = package.get('spec', {})
    required = {'title', 'summary', 'category', 'kind', 'prompt', 'license', 'attribution', 'tags', 'resourceIds', 'output', 'permissions', 'limits', 'evaluation'}
    if not isinstance(spec, dict) or not {'title','category'}.issubset(spec) or set(spec) - required - {'sourceUrl', 'sourceRevision', 'vision'}:
        raise ValueError('Fill title, category and prompt; do not include unexpected spec fields')
    for field, default in [('summary',spec['title']),('kind','HOSTED'),('prompt',''),('license','未注明'),('attribution','未注明')]:
        if spec.get(field) is None or isinstance(spec.get(field), str) and not spec[field].strip():
            spec[field] = default
    code = spec['category'] in ('FRONTEND','BACKEND','ALGORITHM')
    multimodal = spec['category'] == 'MULTIMODAL'
    if multimodal:
        spec.setdefault('vision', {'task': 'IMAGE_UNDERSTANDING', 'datasetMode': 'GROUP'})
        if not isinstance(spec['vision'], dict) or set(spec['vision']) != {'task','datasetMode'} or spec['vision']['task'] not in ('IMAGE_UNDERSTANDING','IMAGE_GENERATION','IMAGE_EDIT') or spec['vision']['datasetMode'] not in ('GROUP','PER_IMAGE'):
            raise ValueError('Invalid multimodal task or dataset grouping')
    for field in ['tags','resourceIds']:
        if spec.get(field) is None: spec[field] = []
    defaults = {'output': {'kind': 'IMAGE_SET' if multimodal and spec['vision']['task']!='IMAGE_UNDERSTANDING' else 'STATIC_SITE' if spec['category']=='FRONTEND' else 'FILES' if code else 'TEXT'},
                'permissions': {'network': False, 'browser': spec['category']=='FRONTEND', 'shell': code, 'networkAllowList': []},
                'limits': {'maxSeconds':3600, 'maxAttempts':1, 'maxTokens':100000},
                'evaluation': {'mode':'HUMAN_RUBRIC','instructions':'按任务要求与评分标准评价作品。'}}
    for field, default in defaults.items():
        value = spec.get(field)
        if value is not None and not isinstance(value, dict): raise ValueError('spec.'+field+' must be an object')
        spec[field] = {**default, **{k:v for k,v in (value or {}).items() if v is not None}}
    spec['output'].setdefault('requiredFiles', ['index.html'] if spec['output']['kind']=='STATIC_SITE' else [])
    if not spec['evaluation'].get('instructions'): spec['evaluation']['instructions'] = defaults['evaluation']['instructions']
    spec['evaluation'].setdefault('criteria', [{'id':'quality','label':'整体质量','description':'根据任务要求，综合评价完成度、正确性与表达质量。','weight':100}] if spec['evaluation']['mode']=='HUMAN_RUBRIC' else [])
    for field, maximum in [('title', 160), ('summary', 2000), ('prompt', 50000), ('license', 160), ('attribution', 200)]:
        value = spec.get(field)
        if not isinstance(value, str) or not value.strip() and not (field=='prompt' and spec['kind']=='EXTERNAL_INDEX') or len(value) > maximum:
            raise ValueError(f'Fill spec.{field} (maximum {maximum} characters)')
    if spec['category'] not in ('FRONTEND', 'BACKEND', 'MATH', 'ALGORITHM', 'WRITING', 'RESEARCH', 'MULTIMODAL') or spec['kind'] not in ('HOSTED', 'EXTERNAL_INDEX', 'ADAPTED'):
        raise ValueError('Invalid category or collection kind')
    if spec['kind'] in ('EXTERNAL_INDEX', 'ADAPTED') and not spec.get('sourceUrl'):
        raise ValueError('External entries require sourceUrl')
    if spec['kind'] == 'ADAPTED' and not spec.get('sourceRevision'):
        raise ValueError('Adapted entries require a fixed sourceRevision')
    if spec['resourceIds'] != []:
        raise ValueError('Keep spec.resourceIds empty; the CLI fills uploaded resource IDs')
    for field in ('limits', 'output', 'evaluation', 'permissions'):
        if not isinstance(spec[field], dict):
            raise ValueError('spec.' + field + ' must be an object')
    permissions = spec['permissions']
    if any(type(permissions.get(k)) is not bool for k in ('network', 'browser', 'shell')) or not isinstance(permissions.get('networkAllowList'), list):
        raise ValueError('Permissions need network/browser/shell booleans and a networkAllowList array')
    if not isinstance(spec['tags'], list) or len(spec['tags']) > 12 or any(not isinstance(t, str) or not t.strip() or len(t) > 40 for t in spec['tags']):
        raise ValueError('Use at most 12 nonempty tags of up to 40 characters')
    for field, maximum in [('maxSeconds', 86400), ('maxAttempts', 100), ('maxTokens', 10000000)]:
        value = spec['limits'].get(field)
        if type(value) is not int or not 1 <= value <= maximum:
            raise ValueError('Invalid limit: ' + field)
    out = spec['output']
    if out.get('kind') not in ('TEXT', 'FILES', 'STATIC_SITE', 'IMAGE_SET') or not isinstance(out.get('requiredFiles'), list):
        raise ValueError('Invalid output definition')
    if out['kind'] == 'TEXT' and out['requiredFiles'] or out['kind'] == 'STATIC_SITE' and 'index.html' not in out['requiredFiles']:
        raise ValueError('TEXT has no required files; STATIC_SITE must require index.html')
    for name in out['requiredFiles']:
        if not isinstance(name, str) or not name or len(name) > 180 or name.startswith('/') or '\\' in name or ':' in name or any(p in ('', '.', '..') for p in name.split('/')):
            raise ValueError('Unsafe required output path')
    evaluation = spec['evaluation']
    mode = evaluation.get('mode')
    if mode not in ('HUMAN_PAIRWISE', 'HUMAN_RUBRIC', 'NUMERIC_EXACT', 'MATH_STRUCTURED', 'HIDDEN_TESTS', 'HTTP_TESTS', 'IMAGE_ANSWERS'):
        raise ValueError('Invalid evaluation mode')
    if not isinstance(evaluation.get('instructions'), str) or not evaluation['instructions'].strip() or len(evaluation['instructions']) > 4000:
        raise ValueError('Fill public evaluation instructions')
    criteria = evaluation.get('criteria')
    if not isinstance(criteria, list) or len(criteria) > 20 or mode == 'HUMAN_RUBRIC' and not criteria:
        raise ValueError('Human rubric mode requires scoring criteria')
    ids, weights = set(), []
    for c in criteria:
        if not isinstance(c, dict) or not isinstance(c.get('id'), str) or not re.fullmatch('[a-z][a-z0-9_]{0,39}', c['id']) or c['id'] in ids:
            raise ValueError('Criteria need unique lowercase IDs')
        for name, maximum in [('label', 100), ('description', 1000)]:
            if not isinstance(c.get(name), str) or not c[name].strip() or len(c[name]) > maximum:
                raise ValueError('Each criterion needs a name and scoring description')
        try:
            weight = Decimal(str(c['weight']))
            if not weight.is_finite() or not Decimal('.01') <= weight <= 100 or weight.as_tuple().exponent < -2:
                raise ValueError('Invalid criterion weight')
            weights.append(weight)
        except (InvalidOperation, KeyError):
            raise ValueError('Invalid criterion weight') from None
        ids.add(c['id'])
    if weights and sum(weights) != 100:
        raise ValueError('Criterion weights must total 100')
    private = {}
    for name in ('numericKeyFile', 'graderFile', 'imageKeyFile'):
        if package.get(name):
            private[name] = (local_path(path.parent, package[name]), None)
            private[name] = (private[name][0], read_json(private[name][0]))
    if len(private) > 1:
        raise ValueError('Choose numericKeyFile or graderFile according to the evaluation mode')
    if spec['kind'] != 'EXTERNAL_INDEX':
        if mode == 'IMAGE_ANSWERS':
            if not multimodal or out['kind'] != 'TEXT' or 'imageKeyFile' not in private:
                raise ValueError('IMAGE_ANSWERS needs MULTIMODAL/TEXT and imageKeyFile')
            key = private['imageKeyFile'][1]
            if set(key) != {'answers', 'caseSensitive'} or type(key['caseSensitive']) is not bool or not isinstance(key['answers'],dict) or not 1 <= len(key['answers']) <= 500:
                raise ValueError('Image key needs answers and caseSensitive')
            for ident, accepted in key['answers'].items():
                if not re.fullmatch(r'case-[0-9]{4}',ident) or not isinstance(accepted,list) or not 1<=len(accepted)<=10 or any(not isinstance(a,str) or not a.strip() or len(a)>2000 for a in accepted):
                    raise ValueError('Each image question needs 1–10 nonempty accepted string answers')
        elif mode == 'NUMERIC_EXACT':
            if spec['category'] != 'MATH' or out['kind'] != 'TEXT' or 'numericKeyFile' not in private:
                raise ValueError('NUMERIC_EXACT needs MATH/TEXT and numericKeyFile')
            key = private['numericKeyFile'][1]
            if set(key) != {'expected', 'absoluteTolerance', 'relativeTolerance'}:
                raise ValueError('Numeric key needs expected, absoluteTolerance and relativeTolerance')
            for field, value in key.items():
                try:
                    number = Decimal(value)
                    if not isinstance(value, str) or not number.is_finite() or field != 'expected' and number < 0:
                        raise ValueError('Invalid numeric key field: ' + field)
                except (InvalidOperation, TypeError):
                    raise ValueError('Numeric values must be finite decimal strings') from None
        elif mode in ('MATH_STRUCTURED', 'HIDDEN_TESTS', 'HTTP_TESTS'):
            if 'graderFile' not in private or private['graderFile'][1].get('kind') != mode:
                raise ValueError('This evaluation mode needs a matching graderFile')
            config = private['graderFile'][1]
            if not isinstance(config.get('questions'), list) or not isinstance(config.get('cases'), list):
                raise ValueError('Grader config needs questions and cases arrays')
            if mode == 'MATH_STRUCTURED' and (spec['category'] != 'MATH' or out['kind'] != 'TEXT' or not config['questions']):
                raise ValueError('Structured math needs MATH/TEXT and questions')
            if mode != 'MATH_STRUCTURED' and (out['kind'] != 'FILES' or not config['cases'] or config.get('runtime') not in ('PYTHON_312_V1', 'NODE_22_V1')):
                raise ValueError('Code graders need FILES, cases and a supported runtime')
        elif private:
            raise ValueError('Human scoring modes do not use private numeric or grader files')
    elif private:
        raise ValueError('External index entries do not accept local graders')
    resources = package.get('resources', [])
    if not isinstance(resources, list) or len(resources) > 20:
        raise ValueError('List at most 20 public resource files')
    private_paths = {p for p, _ in private.values()}
    private_hashes = {hashlib.sha256(p.read_bytes()).hexdigest() for p in private_paths}
    files, names = [], set()
    for relative in resources:
        resource = local_path(path.parent, relative)
        if not (resource.is_file() or multimodal and resource.is_dir()) or resource in private_paths or resource == path:
            raise ValueError('Public resources cannot include private answers or the authoring manifest')
        if multimodal:
            from obh_images import image_files, public_content_hashes
            image_files(resource)
            if any(digest in private_hashes for digest in public_content_hashes(resource)):
                raise ValueError('A public image set contains a configured private answer file')
            files.append((relative, resource, None))
            continue
        data = uploadable(resource)
        if resource.name.lower() in names:
            raise ValueError('Public resource filenames must be unique')
        names.add(resource.name.lower())
        entries = zip_entries(data).values() if resource.suffix == '.zip' else [data]
        if any(hashlib.sha256(content).hexdigest() in private_hashes for content in entries):
            raise ValueError('A public resource contains a configured private answer file')
        files.append((relative, resource, data))
    return package, files, private


def benchmark_validate(args):
    package, files, private = validate_authoring(Path(args.manifest).resolve())
    print(json.dumps({'valid': True, 'slug': package['slug'], 'version': package['number'], 'publicResources': len(files),
                      'privateConfig': list(private), 'serverValidationStillRequired': True}, indent=2))


def upload_file(api, token, path, data, purpose, key):
    boundary = 'obh-' + uuid.uuid4().hex
    body = (f'--{boundary}\r\nContent-Disposition: form-data; name="purpose"\r\n\r\n{purpose}\r\n'
            f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{path.name}"\r\nContent-Type: application/octet-stream\r\n\r\n').encode()
    body += data + f'\r\n--{boundary}--\r\n'.encode()
    raw, _, _ = transport(api + '/api/v1/assets', 'POST', body, token,
                          {'Content-Type': 'multipart/form-data; boundary=' + boundary, 'Idempotency-Key': key})
    return json.loads(raw)


def benchmark_submit(args, *, preserve_rejected=False):
    path = Path(args.manifest).resolve()
    package, files, private = validate_authoring(path)  # Complete local validation before any upload.
    if args.new_version and not package['slug']:
        raise ValueError('Creating a new version requires the existing benchmark slug')
    api = api_origin(args.api)
    token = get_token(api)
    me = json_request(api, '/api/v1/auth/me', token=token)
    from obh_images import source_signature, upload_images
    signature = hashlib.sha256(rfc8785.dumps({'package': package, 'files': {r: source_signature(p) if d is None else hashlib.sha256(d).hexdigest() for r, p, d in files},
                                             'private': {k: hashlib.sha256(p.read_bytes()).hexdigest() for k, (p, _) in private.items()},
                                             'newVersion': args.new_version})).hexdigest()
    receipt_path = path.with_suffix('.authoring-receipt.json')
    if receipt_path.exists():
        receipt = read_json(receipt_path)
        if receipt.get('api') != api or receipt.get('signature') != signature or receipt.get('ownerId') != me['id']:
            raise ValueError('Receipt belongs to different content, account or API. Use a new authoring package for changes.')
    else:
        receipt = {'api': api, 'ownerId': me['id'], 'signature': signature, 'key': 'author-' + uuid.uuid4().hex, 'assets': {}}
        write_json(receipt_path, receipt)
    for index, (relative, resource, data) in enumerate(files):
        if relative not in receipt['assets']:
            uploaded = upload_images(api, token, resource, 'RESOURCE', path.with_suffix('.images-'+str(index)+'-receipt.json')) if data is None else upload_file(api, token, resource, data, 'RESOURCE', receipt['key'] + '-asset-' + str(index))
            receipt['assets'][relative] = uploaded['id']
            write_json(receipt_path, receipt)
    spec = dict(package['spec'])
    spec['resourceIds'] = [receipt['assets'][r] for r, _, _ in files]
    if 'versionId' not in receipt:
        endpoint = '/api/v1/benchmarks/' + package['slug'] + '/versions' if args.new_version else '/api/v1/benchmarks'
        payload = {'number': package['number'], 'spec': spec}
        if not args.new_version:
            payload['slug'] = package['slug']
        version = json_request(api, endpoint, 'POST', payload, token, receipt['key'])
        receipt['versionId'] = version['id']
        write_json(receipt_path, receipt)
    version = json_request(api, '/api/v1/versions/' + receipt['versionId'], token=token)
    if version['status'] == 'DRAFT' or version['status'] == 'REJECTED' and not preserve_rejected:
        if 'numericKeyFile' in private:
            json_request(api, '/api/v1/versions/' + version['id'] + '/numeric-key', 'PUT', private['numericKeyFile'][1], token)
        if 'graderFile' in private:
            json_request(api, '/api/v1/versions/' + version['id'] + '/grader', 'PUT', private['graderFile'][1], token)
        if 'imageKeyFile' in private:
            json_request(api, '/api/v1/versions/' + version['id'] + '/image-key', 'PUT', private['imageKeyFile'][1], token)
        if args.request_review:
            version = json_request(api, '/api/v1/versions/' + version['id'] + '/request-review', 'POST', token=token)
    info = json_request(api, '/api/v1/agent/client')
    receipt['status'] = version['status']
    receipt['editUrl'] = info['frontendBaseUrl'] + '/versions/' + version['id'] + '/edit'
    write_json(receipt_path, receipt)
    result = {'versionId': version['id'], 'status': version['status'], 'editUrl': receipt['editUrl'],
              'fixedUrl': version['fixedUrl'] if version['status'] == 'PUBLISHED' else None,
              'reviewRequired': version['status'] != 'PUBLISHED'}
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return result


def add_commands(commands):
    p = commands.add_parser('login', help='Authorize this CLI in your browser; never asks for the account password')
    p.add_argument('--api', required=True)
    p.add_argument('--scope', action='append', choices=SCOPES)
    p.add_argument('--name', default='OpenBenchHub CLI')
    p.add_argument('--hours', type=int, choices=range(1, 25), default=1)
    p.add_argument('--no-browser', action='store_true')
    p.set_defaults(action=login)
    p = commands.add_parser('logout', help='Revoke the current Agent credential')
    p.add_argument('--api', required=True)
    p.set_defaults(action=logout)
    p = commands.add_parser('auth-status', help='Show authorization permissions and expiry, without printing the credential')
    p.add_argument('--api', required=True)
    p.set_defaults(action=auth_status)
    p = commands.add_parser('pack', help='Package an explicitly selected output file or directory')
    p.add_argument('result')
    p.add_argument('--artifact', required=True)
    p.set_defaults(action=pack)
    p = commands.add_parser('benchmark', help='Create, validate and upload a benchmark package for review')
    nested = p.add_subparsers(dest='benchmark_command', required=True)
    init = nested.add_parser('init')
    init.add_argument('directory')
    init.set_defaults(action=benchmark_init)
    validate = nested.add_parser('validate')
    validate.add_argument('manifest')
    validate.set_defaults(action=benchmark_validate)
    submit = nested.add_parser('submit')
    submit.add_argument('manifest')
    submit.add_argument('--api', required=True)
    submit.add_argument('--new-version', action='store_true')
    submit.add_argument('--request-review', action='store_true')
    submit.set_defaults(action=benchmark_submit)
    from obh_suite import add_suite_commands
    add_suite_commands(commands)
