import contextlib
from datetime import datetime, timedelta, timezone
import io
import json
import os
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import zipfile

import obh_agent as agent


class AgentFilesTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()

    def template(self):
        with contextlib.redirect_stdout(io.StringIO()):
            agent.benchmark_init(SimpleNamespace(directory=str(self.root / 'benchmark')))
        path = self.root / 'benchmark/authoring.json'
        package = agent.read_json(path)
        package['slug'] = 'test-benchmark'
        package['spec'].update(title='Fixture', summary='Fixture', prompt='Test', license='CC0', attribution='Test')
        package['spec']['evaluation']['instructions'] = 'Evaluate fixture'
        package['spec']['evaluation']['criteria'][0]['description'] = 'Quality'
        agent.write_json(path, package)
        return path, package

    def test_rejects_traversal_and_symlinks(self):
        (self.root / 'file.txt').write_text('fixture')
        for name in ('../file.txt', str(self.root / 'file.txt'), 'a\\b'):
            with self.assertRaises(ValueError):
                agent.local_path(self.root, name)
        link = self.root / 'linked'
        try:
            link.symlink_to(self.root / 'file.txt')
        except OSError:
            self.skipTest('OS does not allow creating symlinks')
        with self.assertRaises(ValueError):
            agent.local_path(self.root, 'linked')

    def test_rejects_zip_traversal_and_duplicate_names(self):
        for names in (('../outside.txt',), ('a.txt', 'A.txt')):
            data = io.BytesIO()
            with zipfile.ZipFile(data, 'w') as z:
                for name in names:
                    z.writestr(name, 'fixture')
            with self.assertRaises(ValueError):
                agent.zip_entries(data.getvalue())

    def test_numeric_answer_cannot_be_public_even_in_zip(self):
        path, package = self.template()
        package['spec']['category'] = 'MATH'
        package['spec']['evaluation'].update(mode='NUMERIC_EXACT', criteria=[])
        package['numericKeyFile'] = 'private/answer.json'
        private = path.parent / package['numericKeyFile']
        agent.write_json(private, {'expected':'42', 'absoluteTolerance':'0', 'relativeTolerance':'0'})
        package['resources'] = ['private/answer.json']
        agent.write_json(path, package)
        with self.assertRaisesRegex(ValueError, 'private answers'):
            agent.validate_authoring(path)
        public = path.parent / 'resources/public.zip'
        with zipfile.ZipFile(public, 'w') as z:
            z.writestr('renamed.txt', private.read_bytes())
        package['resources'] = ['resources/public.zip']
        agent.write_json(path, package)
        with self.assertRaisesRegex(ValueError, 'configured private answer'):
            agent.validate_authoring(path)

    def test_invalid_nested_spec_reports_validation_error(self):
        path, package = self.template()
        for field in ('limits', 'permissions', 'evaluation', 'output'):
            bad = json.loads(json.dumps(package))
            bad['spec'][field] = []
            agent.write_json(path, bad)
            with self.assertRaisesRegex(ValueError, 'must be an object'):
                agent.validate_authoring(path)

    def result(self):
        path = self.root / 'result.json'
        agent.write_json(path, {'schema':'openbenchhub/result/v1', 'versionId':'fixture'})
        agent.write_json(self.root / 'benchmark.json', {'versionId':'fixture', 'spec':{'output':{'requiredFiles':['index.html']}}})
        (self.root / 'output').mkdir()
        (self.root / 'output/index.html').write_text('<h1>fixture</h1>')
        return path

    def test_pack_correct_layout_required_files_and_receipt_immutability(self):
        path = self.result()
        with contextlib.redirect_stdout(io.StringIO()):
            agent.pack(SimpleNamespace(result=path, artifact='output'))
        artifact = self.root / agent.read_json(path)['artifactPath']
        self.assertEqual(set(agent.zip_entries(artifact.read_bytes())), {'index.html'})
        agent.write_json(path.with_suffix('.submission-receipt.json'), {})
        with self.assertRaisesRegex(ValueError, 'upload receipt'):
            agent.pack(SimpleNamespace(result=path, artifact='output'))

    def test_pack_rejects_credentials_in_folder_and_existing_zip(self):
        path = self.result()
        (self.root / 'output/.env').write_text('fixture-secret')
        with self.assertRaisesRegex(ValueError, 'credentials'):
            agent.pack(SimpleNamespace(result=path, artifact='output'))
        with zipfile.ZipFile(self.root / 'ready.zip', 'w') as z:
            z.writestr('index.html', 'fixture')
            z.writestr('nested/credentials.json', 'fixture-secret')
        with self.assertRaisesRegex(ValueError, 'credentials'):
            agent.pack(SimpleNamespace(result=path, artifact='ready.zip'))

    def test_pack_rejects_symlink_directory(self):
        path = self.result()
        try:
            (self.root / 'output/link').symlink_to(self.root, target_is_directory=True)
        except OSError:
            self.skipTest('OS does not allow creating symlinks')
        with self.assertRaisesRegex(ValueError, 'Symlinks'):
            agent.pack(SimpleNamespace(result=path, artifact='output'))

    def test_credential_roundtrip_expiry_and_origin_isolation(self):
        api = 'http://localhost:18082'
        with patch.dict(os.environ, {'OBH_HOME':str(self.root / 'credentials'), 'OBH_TOKEN':''}):
            response = {'accessToken':'fixture-token', 'scopes':['submissions:write'], 'expiresAt':(datetime.now(timezone.utc)+timedelta(hours=1)).isoformat()}
            agent.store_credential(api, response)
            self.assertEqual(agent.get_token(api), 'fixture-token')
            self.assertNotIn('fixture-token', agent.credential_path(api).read_text())
            with self.assertRaisesRegex(ValueError, 'login'):
                agent.get_token('http://localhost:18080')
            response['expiresAt'] = (datetime.now(timezone.utc)-timedelta(hours=1)).isoformat()
            agent.store_credential(api, response)
            with self.assertRaisesRegex(ValueError, 'expired'):
                agent.get_token(api)


if __name__ == '__main__':
    unittest.main()
