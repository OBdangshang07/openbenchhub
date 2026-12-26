import contextlib
import io
import json
import os
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import uuid

import obh_agent as agent
import obh_suite as suite


class FixtureServer:
    """Explicit synthetic protocol fixture; never connects to a project database."""
    def __init__(self):
        self.scopes = ['suites:write', 'benchmarks:write']
        self.owner = 'fixture-owner'
        self.versions = {}
        self.suites = {}
        self.keys = {}
        self.calls = []
        self.drop_create_response = False

    def version(self, slug, status='PUBLISHED', number='1.0.0'):
        value = {'id': str(uuid.uuid4()), 'slug': slug, 'number': number, 'status': status, 'spec': {'kind': 'HOSTED'}}
        self.versions[value['id']] = value
        return value

    def request(self, api, path, method='GET', body=None, token=None, key=None):
        self.calls.append((method, path, key))
        if path == '/api/v1/agent/session':
            return {'scopes': self.scopes}
        if path == '/api/v1/auth/me':
            return {'id': self.owner}
        if path == '/api/v1/agent/client':
            return {'frontendBaseUrl': 'http://localhost:5175'}
        if path == '/api/v1/benchmarks' and method == 'POST':
            if key not in self.keys:
                v = self.version(body['slug'], 'DRAFT', body['number'])
                v['spec'] = body['spec'].copy()
                self.keys[key] = v['id']
            return dict(self.versions[self.keys[key]])
        if path.startswith('/api/v1/benchmarks/'):
            slug = path.split('/')[4]
            return [dict(v) for v in self.versions.values() if v['slug'] == slug]
        if path.startswith('/api/v1/versions/'):
            v = self.versions[path.split('/')[4]]
            if method == 'POST':
                self.assert_draft(v)
                v['status'] = 'IN_REVIEW'
            return dict(v)
        if path == '/api/v1/suites' and method == 'POST':
            if key not in self.keys:
                identifier = str(uuid.uuid4())
                self.keys[key] = identifier
                self.suites[identifier] = {'id': identifier, 'status': 'DRAFT', 'definition': body.copy()}
            if self.drop_create_response:
                self.drop_create_response = False
                raise ValueError('Response lost after the server committed')
            return dict(self.suites[self.keys[key]])
        if path.startswith('/api/v1/suites/'):
            s = self.suites[path.split('/')[4]]
            if method == 'POST':
                self.assert_draft(s)
                s['status'] = 'IN_REVIEW'
            return dict(s)
        raise AssertionError((method, path))

    @staticmethod
    def assert_draft(resource):
        if resource['status'] != 'DRAFT':
            raise ValueError('HTTP 409: CONFLICT')


class SuiteWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.path = self.root / 'suite.json'
        self.package = {'schema': suite.SCHEMA, 'slug': 'fixture-suite', 'number': '1.0.0',
                        'title': 'Synthetic test collection', 'minimumRuns': 3, 'members': []}
        self.args = SimpleNamespace(manifest=str(self.path), api='http://localhost:18082', request_review=True)
        self.server = FixtureServer()
        self.addCleanup(patch.stopall)
        patch.object(agent, 'get_token', return_value='fixture-token').start()
        patch.object(agent, 'json_request', side_effect=self.server.request).start()

    def write(self):
        agent.write_json(self.path, self.package)

    def run_submit(self):
        self.write()
        with contextlib.redirect_stdout(io.StringIO()):
            return suite.suite_submit(self.args)

    def run_status(self):
        with contextlib.redirect_stdout(io.StringIO()):
            return suite.suite_status(self.args)

    def existing(self, slug='fixture-one'):
        v = self.server.version(slug)
        self.package['members'].append({'versionId': v['id'], 'weight': 1})
        return v

    def child(self, slug='fixture-new'):
        root = self.root / 'benchmarks' / slug
        with contextlib.redirect_stdout(io.StringIO()):
            agent.benchmark_init(SimpleNamespace(directory=str(root)))
        path = root / 'authoring.json'
        package = agent.read_json(path)
        package.update(slug=slug)
        package['spec'].update(title='Synthetic task', summary='Fixture', prompt='Fixture only', license='CC0', attribution='Test')
        package['spec']['evaluation']['instructions'] = 'Synthetic grading instructions'
        package['spec']['evaluation']['criteria'][0]['description'] = 'Synthetic rubric'
        agent.write_json(path, package)
        self.package['members'].append({'authoringFile': path.relative_to(self.root).as_posix(), 'weight': 2})
        return path, package

    def test_existing_versions_create_and_replay_without_duplicate_or_auto_approval(self):
        self.existing()
        first = self.run_submit()
        second = self.run_submit()
        self.assertEqual(first['suiteId'], second['suiteId'])
        self.assertEqual(second['status'], 'IN_REVIEW')
        self.assertEqual(len(self.server.suites), 1)
        self.assertEqual(sum(method == 'POST' and path.endswith('/request-review') for method, path, _ in self.server.calls), 1)

    def test_unified_collection_keeps_description_and_external_index_across_resume(self):
        version = self.existing()
        version['spec']['kind'] = 'EXTERNAL_INDEX'
        self.package.update(description='Community topic description', rankingEnabled=False)
        result = self.run_submit()
        definition = self.server.suites[result['suiteId']]['definition']
        self.assertEqual(definition['description'], 'Community topic description')
        self.assertFalse(definition['rankingEnabled'])
        self.assertEqual(self.run_submit()['suiteId'], result['suiteId'])
        self.assertEqual(len(self.server.suites), 1)

    def test_collection_reference_alias_cannot_repeat_the_same_fixed_version(self):
        version = self.existing()
        self.package['rankingEnabled'] = False
        self.package['members'].append({'url': 'http://localhost:18082/b/' + version['slug'] + '/v/1.0.0', 'weight': 1})
        with self.assertRaisesRegex(ValueError, 'fixed version may appear only once'):
            self.run_submit()
        self.assertFalse(self.server.suites)

    def test_lost_create_response_reuses_idempotency_key(self):
        self.existing()
        self.server.drop_create_response = True
        with self.assertRaisesRegex(ValueError, 'Response lost'):
            self.run_submit()
        result = self.run_submit()
        self.assertEqual(len(self.server.suites), 1)
        keys = [key for method, path, key in self.server.calls if method == 'POST' and path == '/api/v1/suites']
        self.assertEqual(len(keys), 2)
        self.assertEqual(keys[0], keys[1])
        self.assertEqual(result['status'], 'IN_REVIEW')

    def test_new_benchmark_waits_then_resumes_after_review_and_status_never_writes(self):
        self.existing()
        self.child()
        v = self.server.version('fixture-new', 'IN_REVIEW')
        with patch.object(agent, 'benchmark_submit', return_value={'versionId': v['id']}) as upload:
            result = self.run_submit()
            self.assertEqual(result['status'], 'WAITING_FOR_BENCHMARK_REVIEW')
            self.assertFalse(self.server.suites)
            v['status'] = 'PUBLISHED'
            count = len(self.server.calls)
            self.assertEqual(self.run_status()['status'], 'READY_TO_CREATE')
            self.assertTrue(all(method == 'GET' for method, _, _ in self.server.calls[count:]))
            result = self.run_submit()
            self.assertEqual(result['status'], 'IN_REVIEW')
            self.assertEqual(upload.call_count, 1)
            self.assertEqual(len(self.server.suites[result['suiteId']]['definition']['members']), 2)

    def test_rejected_child_is_reported_without_resubmitting_unchanged_content(self):
        self.child()
        v = self.server.version('fixture-new', 'IN_REVIEW')
        with patch.object(agent, 'benchmark_submit', return_value={'versionId': v['id']}):
            self.run_submit()
            v['status'] = 'REJECTED'
            count = len(self.server.calls)
            self.assertEqual(self.run_submit()['status'], 'BLOCKED_BY_BENCHMARKS')
            self.assertTrue(all(method == 'GET' for method, _, _ in self.server.calls[count:]))
            self.assertFalse(self.server.suites)

    def test_missing_suite_permission_stops_before_any_write(self):
        self.existing()
        self.server.scopes = ['benchmarks:write']
        with self.assertRaisesRegex(ValueError, '--scope suites:write'):
            self.run_submit()
        self.assertTrue(all(method == 'GET' for method, _, _ in self.server.calls))
        self.assertFalse(self.path.with_suffix('.suite-receipt.json').exists())

    def test_child_receipt_recovers_if_suite_receipt_save_failed_then_child_was_rejected(self):
        # Exercise the actual child uploader, including the separate child receipt.
        child_path, _ = self.child()
        original_write = agent.write_json

        def fail_suite_checkpoint(path, value):
            if path == self.path.with_suffix('.suite-receipt.json') and value.get('members'):
                raise OSError('Simulated interruption while saving suite checkpoint')
            original_write(path, value)

        with patch.object(agent, 'write_json', side_effect=fail_suite_checkpoint):
            with self.assertRaisesRegex(OSError, 'Simulated interruption'):
                self.run_submit()
        child_receipt = agent.read_json(child_path.with_suffix('.authoring-receipt.json'))
        version = self.server.versions[child_receipt['versionId']]
        self.assertEqual(version['status'], 'IN_REVIEW')
        version['status'] = 'REJECTED'
        count = len(self.server.calls)
        self.assertEqual(self.run_submit()['status'], 'BLOCKED_BY_BENCHMARKS')
        self.assertTrue(all(method == 'GET' for method, _, _ in self.server.calls[count:]))
        self.assertEqual(len(self.server.versions), 1)
        self.assertFalse(self.server.suites)

    def test_entire_local_batch_is_validated_before_remote_calls(self):
        self.existing()
        self.child()
        self.package['members'].append({'authoringFile': '../outside.json', 'weight': 1})
        with self.assertRaises(ValueError):
            self.run_submit()
        self.assertEqual(self.server.calls, [])

    def test_fixed_url_origin_latest_and_duplicate_family_validation(self):
        v = self.existing()
        self.package['members'].append({'url': 'http://localhost:5175/b/fixture-one/v/1.0.0', 'weight': 1})
        with self.assertRaisesRegex(ValueError, 'only once'):
            self.run_submit()
        self.package['members'] = [{'url': 'https://foreign.example/b/task/v/1.0.0', 'weight': 1}]
        with self.assertRaisesRegex(ValueError, 'another server'):
            self.run_submit()
        self.package['members'] = [{'url': 'http://localhost:5175/b/task', 'weight': 1}]
        with self.assertRaisesRegex(ValueError, 'fixed benchmark'):
            self.run_submit()
        self.package['members'] = [{'url': 'http://localhost:5175/b/fixture-one/v/1.0.0', 'weight': 1}]
        result = self.run_submit()
        self.assertEqual(result['members'][0]['versionId'], v['id'])

    def test_receipt_is_bound_to_account_origin_and_content(self):
        self.existing()
        self.run_submit()
        self.server.owner = 'another-owner'
        with self.assertRaisesRegex(ValueError, 'different content, account or API'):
            self.run_submit()
        self.server.owner = 'fixture-owner'
        self.package['title'] = 'Changed local title'
        with self.assertRaisesRegex(ValueError, 'different content, account or API'):
            self.run_submit()

    def test_server_collection_edits_cannot_be_silently_submitted(self):
        self.existing()
        self.args.request_review = False
        first = self.run_submit()
        self.server.suites[first['suiteId']]['definition']['title'] = 'Edited elsewhere'
        self.args.request_review = True
        with self.assertRaisesRegex(ValueError, 'edited separately'):
            self.run_submit()
        self.assertEqual(self.server.suites[first['suiteId']]['status'], 'DRAFT')

    def test_cross_benchmark_private_answer_cannot_be_public(self):
        a, package_a = self.child('private-math')
        package_a['spec']['category'] = 'MATH'
        package_a['spec']['evaluation'].update(mode='NUMERIC_EXACT', criteria=[])
        package_a['numericKeyFile'] = 'private/answer.json'
        agent.write_json(a.parent / 'private/answer.json', {'expected': '42', 'absoluteTolerance': '0', 'relativeTolerance': '0'})
        agent.write_json(a, package_a)
        b, package_b = self.child('public-writing')
        (b.parent / 'resources/task.txt').write_bytes((a.parent / 'private/answer.json').read_bytes())
        package_b['resources'] = ['resources/task.txt']
        agent.write_json(b, package_b)
        with self.assertRaisesRegex(ValueError, 'private answer from this collection'):
            self.run_submit()
        self.assertEqual(self.server.calls, [])

    def test_lock_prevents_concurrent_package_writers_and_releases(self):
        self.existing()
        self.write()
        with suite.package_lock(self.path):
            with self.assertRaisesRegex(ValueError, 'Another CLI'):
                self.run_submit()
        self.assertEqual(self.run_submit()['status'], 'IN_REVIEW')


if __name__ == '__main__':
    unittest.main()
