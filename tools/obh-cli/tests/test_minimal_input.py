import json
from pathlib import Path
import tempfile
import unittest
from obh_agent import validate_authoring
from obh_cli import validate_run


class MinimalInputTest(unittest.TestCase):
    def check_package(self, spec, **extras):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'authoring.json'
            path.write_text(json.dumps({'schema':'openbenchhub/authoring/v1','spec':spec,**extras}),encoding='utf-8')
            return validate_authoring(path)[0]

    def test_minimal_benchmark_gets_non_license_defaults_and_optional_link(self):
        package = self.check_package({'title':'最小测试','category':'FRONTEND','prompt':'制作页面'})
        self.assertIsNone(package['slug'])
        self.assertEqual(package['number'],'1.0.0')
        self.assertEqual(package['spec']['license'],'未注明')
        self.assertEqual(package['spec']['output'],{'kind':'STATIC_SITE','requiredFiles':['index.html']})
        self.assertEqual(package['spec']['evaluation']['criteria'][0]['weight'],100)

    def test_optional_fields_still_reject_invalid_values_and_missing_private_grader(self):
        spec={'title':'Fixture','category':'MATH','prompt':'Solve'}
        for change in [{'limits':{'maxSeconds':0}}, {'evaluation':{'mode':'NUMERIC_EXACT'}}, {'kind':'ADAPTED','sourceUrl':'https://example.org'}]:
            with self.assertRaises(ValueError): self.check_package(spec|change)
        with self.assertRaises(ValueError): self.check_package(spec, slug='bad--slug')

    def test_unknown_run_metadata_is_not_mutated_or_fabricated(self):
        for run in [{}, {'model':None}, {'model':''}, {'model':'M'}, {'model':'M','networkUsed':None,'durationSeconds':None,'totalTokens':None}]:
            before=json.dumps(run,sort_keys=True)
            validate_run(run)
            self.assertEqual(json.dumps(run,sort_keys=True),before)
        validate_run({'model':'M','networkUsed':False,'durationSeconds':0,'attempts':1})

    def test_invalid_optional_measurements_rejected(self):
        for change in [{'model':42},{'model':'x'*161},{'attempts':0},{'durationSeconds':-1},{'totalTokens':False},{'networkUsed':'false'},{'provider':42}]:
            with self.assertRaises(ValueError): validate_run({'model':'M'}|change)

    def test_reasoning_effort_optional_and_provider_specific(self):
        for effort in (None, '', 'high', 'xhigh', 'provider-specific-max'):
            validate_run({'model':'M','reasoningEffort':effort})
        validate_run({'model':'M'})
        for invalid in (42, True, ['high'], 'x'*81):
            with self.assertRaises(ValueError):validate_run({'model':'M','reasoningEffort':invalid})


if __name__=='__main__':unittest.main()
