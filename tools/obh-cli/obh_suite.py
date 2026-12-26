"""Resumable collection authoring; never executes tasks or approves publication."""
from __future__ import annotations

from contextlib import contextmanager, redirect_stdout
import hashlib
import io
import json
import os
from pathlib import Path
import re
from types import SimpleNamespace
from urllib.parse import urlsplit
import uuid

import rfc8785
import obh_agent as agent

SCHEMA = 'openbenchhub/suite-authoring/v1'
SLUG = r'[a-z0-9]+(?:-[a-z0-9]+)*'
VERSION = r'(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)'
UUID = r'[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'


def fixed_reference(url):
    agent.origin(url)
    parsed = urlsplit(url)
    match = re.fullmatch(r'/b/(' + SLUG + r')/(?:v|versions)/(' + VERSION + r')(?:/benchmark\.json)?/?', parsed.path)
    if parsed.query or parsed.fragment or not match:
        raise ValueError('Use a fixed benchmark version URL, not the latest-version page')
    return match.group(1), match.group(2)


def validate_package(path):
    package = agent.read_json(path)
    required = {'schema', 'slug', 'number', 'title', 'minimumRuns', 'members'}
    if not required.issubset(package) or set(package) - required - {'description', 'rankingEnabled'} or package['schema'] != SCHEMA:
        raise ValueError('Unsupported suite schema or fields; use obh suite init')
    for key, pattern, maximum in [('slug', SLUG, 80), ('number', VERSION, 40)]:
        value = package[key]
        if not isinstance(value, str) or len(value) > maximum or not re.fullmatch(pattern, value):
            raise ValueError('Invalid suite ' + key)
    if not isinstance(package['title'], str) or not package['title'].strip() or len(package['title']) > 160:
        raise ValueError('Fill suite title (1–160 characters)')
    if type(package['minimumRuns']) is not int or not 3 <= package['minimumRuns'] <= 100:
        raise ValueError('minimumRuns must be an integer between 3 and 100')
    if not isinstance(package.get('description', ''), str) or len(package.get('description', '')) > 4000:
        raise ValueError('description must be a string up to 4000 characters')
    if type(package.get('rankingEnabled', True)) is not bool:
        raise ValueError('rankingEnabled must be a boolean')
    members = package['members']
    if not isinstance(members, list) or not 1 <= len(members) <= 100:
        raise ValueError('Choose 1–100 members')
    authored, seen, families = {}, set(), set()
    for index, member in enumerate(members):
        if not isinstance(member, dict):
            raise ValueError('Each member must be an object')
        refs = set(member) & {'versionId', 'url', 'authoringFile'}
        if len(refs) != 1 or set(member) - refs - {'weight', 'newVersion'}:
            raise ValueError('Each member needs exactly one versionId, url or authoringFile')
        if type(member.get('weight')) is not int or not 1 <= member['weight'] <= 100:
            raise ValueError('Member weight must be an integer between 1 and 100')
        ref = next(iter(refs))
        value = member[ref]
        if not isinstance(value, str) or not value:
            raise ValueError('Member reference must be a nonempty string')
        if 'newVersion' in member and (ref != 'authoringFile' or type(member['newVersion']) is not bool):
            raise ValueError('newVersion is a boolean available only for authoringFile members')
        family = None
        if ref == 'versionId':
            if not re.fullmatch(UUID, value):
                raise ValueError('versionId must be a lowercase UUID')
        elif ref == 'url':
            family, _ = fixed_reference(value)
        else:
            authoring_path = agent.local_path(path.parent, value)
            child, files, private = agent.validate_authoring(authoring_path)
            if package.get('rankingEnabled', True) and child['spec']['kind'] == 'EXTERNAL_INDEX':
                raise ValueError('External indexes cannot be runnable collection members')
            authored[index] = (authoring_path, child, files, private)
            family = child['slug']
        target = (ref, value)
        if target in seen or package.get('rankingEnabled', True) and family is not None and family in families:
            raise ValueError('A benchmark may appear only once, including across versions')
        seen.add(target)
        if family is not None:
            families.add(family)
    # A public resource in benchmark B must not leak benchmark A's private answers.
    private_hashes = {hashlib.sha256(p.read_bytes()).hexdigest()
                      for _, _, _, private in authored.values() for p, _ in private.values()}
    child_hashes = {}
    for index, (_, child, files, private) in authored.items():
        for _, resource, data in files:
            from obh_images import public_content_hashes, source_signature
            hashes = public_content_hashes(resource) if data is None else (hashlib.sha256(content).hexdigest() for content in (agent.zip_entries(data).values() if resource.suffix == '.zip' else [data]))
            if any(digest in private_hashes for digest in hashes):
                raise ValueError('A public resource contains a private answer from this collection')
        child_hashes[str(index)] = {'package': child,
                                   'files': {r: source_signature(p) if d is None else hashlib.sha256(d).hexdigest() for r, p, d in files},
                                   'private': {k: hashlib.sha256(p.read_bytes()).hexdigest() for k, (p, _) in private.items()}}
    signature = hashlib.sha256(rfc8785.dumps({'package': package, 'children': child_hashes})).hexdigest()
    return package, authored, signature


@contextmanager
def package_lock(path):
    # OS advisory locks release automatically if the process crashes. No stale PID guesses.
    with path.with_suffix('.suite-lock').open('a+b') as handle:
        handle.seek(0, os.SEEK_END)
        if handle.tell() == 0:
            handle.write(b'0')
            handle.flush()
        handle.seek(0)
        try:
            if os.name == 'nt':
                import msvcrt
                msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(handle.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            raise ValueError('Another CLI process is using this suite package; retry after it finishes') from None
        try:
            yield
        finally:
            handle.seek(0)
            if os.name == 'nt':
                msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.flock(handle.fileno(), fcntl.LOCK_UN)


def suite_init(args):
    root = Path(args.directory).resolve()
    if root.exists():
        raise ValueError('Choose a new directory to avoid overwriting files')
    root.mkdir(parents=True)
    (root / 'benchmarks').mkdir()
    agent.write_json(root / 'suite.json', {'schema': SCHEMA, 'slug': '', 'number': '1.0.0',
                                          'title': '', 'minimumRuns': 3, 'members': []})
    (root / '.gitignore').write_text('*.suite-receipt.json\n*.suite-lock\n**/*.authoring-receipt.json\n**/private/\n', encoding='utf-8')
    print('Created ' + str(root / 'suite.json') + '. Add fixed versionId/url members or local authoringFile members; each needs weight.')


def suite_validate(args):
    package, authored, _ = validate_package(Path(args.manifest).resolve())
    print(json.dumps({'valid': True, 'slug': package['slug'], 'version': package['number'],
                      'members': len(package['members']), 'localBenchmarks': len(authored),
                      'serverValidationStillRequired': True}, indent=2))


def required_scopes(authored, readonly):
    return {'suites:write'} | ({'benchmarks:write'} if authored and not readonly else set())


def resolve_member(api, token, member, info):
    if 'versionId' in member:
        return agent.json_request(api, '/api/v1/versions/' + member['versionId'], token=token)
    url = member['url']
    if agent.origin(url) not in {agent.origin(api), agent.origin(info['frontendBaseUrl'])}:
        raise ValueError('Member URL belongs to another server; use a version hosted by this API')
    slug, number = fixed_reference(url)
    versions = agent.json_request(api, '/api/v1/benchmarks/' + slug + '/versions', token=token)
    found = next((v for v in versions if v['number'] == number), None)
    if found is None:
        raise ValueError('Fixed benchmark version was not found: ' + slug + ' v' + number)
    return found


def send_review(api, kind, resource, token):
    if resource['status'] != 'DRAFT':
        return resource
    endpoint = '/api/v1/' + kind + '/' + resource['id']
    try:
        return agent.json_request(api, endpoint + '/request-review', 'POST', token=token)
    except ValueError as error:
        # Another caller or a lost response may have already completed the transition.
        if not str(error).startswith('HTTP 409:'):
            raise
        current = agent.json_request(api, endpoint, token=token)
        if current['status'] not in ('IN_REVIEW', 'PUBLISHED'):
            raise error
        return current


def execute(args, readonly=False):
    path = Path(args.manifest).resolve()
    with package_lock(path):
        return execute_locked(args, path, readonly)


def execute_locked(args, path, readonly):
    package, authored, signature = validate_package(path)
    api = agent.api_origin(args.api)
    token = agent.get_token(api)
    session = agent.json_request(api, '/api/v1/agent/session', token=token)
    needed = required_scopes(authored, readonly)
    if not needed.issubset(set(session['scopes'])):
        raise ValueError('Authorize this CLI with ' + ' '.join('--scope ' + s for s in sorted(needed)))
    me = agent.json_request(api, '/api/v1/auth/me', token=token)
    info = agent.json_request(api, '/api/v1/agent/client')
    receipt_path = path.with_suffix('.suite-receipt.json')
    if receipt_path.exists():
        receipt = agent.read_json(receipt_path)
        if (receipt.get('api'), receipt.get('ownerId'), receipt.get('signature')) != (api, me['id'], signature):
            raise ValueError('Receipt belongs to different content, account or API. Preserve it and use a new package for changes.')
    elif readonly:
        raise ValueError('No suite receipt exists. Run obh suite submit first.')
    else:
        receipt = {'api': api, 'ownerId': me['id'], 'signature': signature, 'key': 'suite-' + uuid.uuid4().hex, 'members': {}}
    resolved, families, existing_versions = {}, set(), set()
    # Resolve all existing members before uploading anything. Latest URLs are never accepted.
    for index, member in enumerate(package['members']):
        if index in authored:
            family = authored[index][1]['slug']
        else:
            version = resolve_member(api, token, member, info)
            if version['status'] != 'PUBLISHED' or package.get('rankingEnabled', True) and version['spec']['kind'] == 'EXTERNAL_INDEX':
                raise ValueError('Existing members must be published and runnable: ' + version['slug'])
            if version['id'] in existing_versions:
                raise ValueError('A fixed version may appear only once')
            existing_versions.add(version['id'])
            resolved[index] = version
            family = version['slug']
        if package.get('rankingEnabled', True) and family in families:
            raise ValueError('A benchmark may appear only once, including across reference formats')
        families.add(family)
    if not readonly:
        agent.write_json(receipt_path, receipt)
    for index, (authoring_path, _, _, _) in authored.items():
        previous = receipt['members'].get(str(index))
        if previous:
            version = agent.json_request(api, '/api/v1/versions/' + previous, token=token)
            if not readonly and args.request_review:
                version = send_review(api, 'versions', version, token)
        elif readonly:
            continue
        else:
            with redirect_stdout(io.StringIO()):
                child = agent.benchmark_submit(SimpleNamespace(manifest=str(authoring_path), api=api,
                    new_version=package['members'][index].get('newVersion', False), request_review=args.request_review),
                    preserve_rejected=True)
            receipt['members'][str(index)] = child['versionId']
            agent.write_json(receipt_path, receipt)
            version = agent.json_request(api, '/api/v1/versions/' + child['versionId'], token=token)
        resolved[index] = version
    members = [{'index': i, 'versionId': resolved[i]['id'] if i in resolved else None,
                'status': resolved[i]['status'] if i in resolved else 'NOT_UPLOADED',
                'editUrl': info['frontendBaseUrl'] + '/versions/' + resolved[i]['id'] + '/edit' if i in authored and i in resolved else None}
               for i in range(len(package['members']))]
    if any(m['status'] != 'PUBLISHED' for m in members):
        blocked = any(m['status'] in ('REJECTED', 'WITHDRAWN') for m in members)
        result = {'status': 'BLOCKED_BY_BENCHMARKS' if blocked else 'WAITING_FOR_BENCHMARK_REVIEW',
                  'suiteId': receipt.get('suiteId'), 'members': members,
                  'nextAction': 'Review or correct the benchmark drafts; after every member is published, rerun the same suite submit command. Nothing was auto-approved.'}
    else:
        definition = {k: package[k] for k in ('slug', 'number', 'title', 'minimumRuns')}
        if package.get('description'):
            definition['description'] = package['description']
        if package.get('rankingEnabled') is False:
            definition['rankingEnabled'] = False
        definition['members'] = [{'versionId': resolved[i]['id'], 'weight': m['weight']} for i, m in enumerate(package['members'])]
        if 'suiteId' not in receipt and not readonly:
            suite = agent.json_request(api, '/api/v1/suites', 'POST', definition, token, receipt['key'])
            receipt['suiteId'] = suite['id']
            agent.write_json(receipt_path, receipt)
        if 'suiteId' in receipt:
            suite = agent.json_request(api, '/api/v1/suites/' + receipt['suiteId'], token=token)
            if suite['definition'] != definition:
                raise ValueError('The server collection was edited separately; inspect it on the website before proceeding')
            if not readonly and args.request_review:
                suite = send_review(api, 'suites', suite, token)
            result = {'suiteId': suite['id'], 'status': suite['status'], 'members': members,
                      'url': info['frontendBaseUrl'] + '/suites/' + suite['id'],
                      'reviewNote': suite.get('reviewNote'), 'reviewRequired': suite['status'] != 'PUBLISHED'}
        else:
            result = {'suiteId': None, 'status': 'READY_TO_CREATE', 'members': members,
                      'nextAction': 'All members are published. Rerun suite submit to create the collection.'}
    if not readonly:
        receipt['status'] = result['status']
        agent.write_json(receipt_path, receipt)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return result


def suite_submit(args):
    return execute(args)


def suite_status(args):
    return execute(args, readonly=True)


def add_suite_commands(commands):
    parser = commands.add_parser('suite', help='Create, validate, submit and resume a benchmark collection')
    nested = parser.add_subparsers(dest='suite_command', required=True)
    init = nested.add_parser('init')
    init.add_argument('directory')
    init.set_defaults(action=suite_init)
    validate = nested.add_parser('validate')
    validate.add_argument('manifest')
    validate.set_defaults(action=suite_validate)
    for name, action in [('submit', suite_submit), ('status', suite_status)]:
        command = nested.add_parser(name)
        command.add_argument('manifest')
        command.add_argument('--api', required=True)
        if name == 'submit':
            command.add_argument('--request-review', action='store_true')
        command.set_defaults(action=action)
