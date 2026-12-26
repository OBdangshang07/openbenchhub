import contextlib
import io
import json
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import obh_cli as cli


class ModelLookupTest(unittest.TestCase):
    def test_resolution_encodes_names_without_requesting_credentials(self):
        args = SimpleNamespace(api='http://localhost:18082', model_command='resolve', name='Deepseek V4.1 Flash', provider='中转来源', model_id=None)
        output = io.StringIO()
        with patch('obh_agent.json_request', return_value={'status': 'AMBIGUOUS', 'model': None, 'candidates': []}) as request, patch('obh_agent.get_token', side_effect=AssertionError('Public lookup must not access credentials')), contextlib.redirect_stdout(output):
            cli.models(args)
        path = request.call_args.args[1]
        self.assertIn('name=Deepseek+V4.1+Flash', path)
        self.assertIn('provider=%', path)
        self.assertEqual(json.loads(output.getvalue())['status'], 'AMBIGUOUS')

    def test_explicit_identity_is_sent_to_server_without_local_guessing(self):
        args = SimpleNamespace(api='http://localhost:18082', model_command='resolve', name='Different Model', provider='', model_id='12345678-1234-1234-1234-123456789abc')
        output = io.StringIO()
        with patch('obh_agent.json_request', return_value={'status': 'CONFLICT', 'model': None, 'candidates': []}) as request, contextlib.redirect_stdout(output):
            cli.models(args)
        self.assertIn('modelIdentityId=' + args.model_id, request.call_args.args[1])
        self.assertEqual(json.loads(output.getvalue())['status'], 'CONFLICT')


if __name__ == '__main__':
    unittest.main()
