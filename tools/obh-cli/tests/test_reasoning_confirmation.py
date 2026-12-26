import json
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import obh_cli as cli

class ReasoningConfirmationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / 'result.json'
        self.result = {'run': {'model': 'Synthetic model'}}
        self.args = SimpleNamespace(reasoning_effort=None, reasoning_unknown=False)

    def test_noninteractive_missing_defers_confirmation_to_website(self):
        with patch.object(sys.stdin, 'isatty', return_value=False), patch('builtins.input') as prompt:
            cli.confirm_reasoning(self.args, self.result, self.path)
            prompt.assert_not_called()
        self.assertFalse(self.path.exists())

    def test_explicit_actual_setting_is_saved_and_not_inferred(self):
        self.args.reasoning_effort = ' Max '
        cli.confirm_reasoning(self.args, self.result, self.path)
        self.assertEqual(json.loads(self.path.read_text())['run']['reasoningEffort'], 'Max')

    def test_supplied_setting_never_reprompts(self):
        self.result['run']['reasoningEffort'] = 'provider-specific'
        with patch('builtins.input') as prompt:
            cli.confirm_reasoning(self.args, self.result, self.path)
            prompt.assert_not_called()

    def test_explicit_unknown_remains_unknown_and_retry_does_not_reprompt(self):
        self.args.reasoning_unknown = True
        cli.confirm_reasoning(self.args, self.result, self.path)
        self.assertNotIn('reasoningEffort', self.result['run'])
        self.path.with_suffix('.submission-receipt.json').write_text(json.dumps({'reasoningEffortConfirmed': True}))
        self.args.reasoning_unknown = False
        with patch('builtins.input') as prompt:
            cli.confirm_reasoning(self.args, self.result, self.path)
            prompt.assert_not_called()

    def test_interactive_missing_also_defers_without_prompting(self):
        with patch.object(sys.stdin, 'isatty', return_value=True), patch('builtins.input') as prompt:
            cli.confirm_reasoning(self.args, self.result, self.path)
            prompt.assert_not_called()
        self.assertNotIn('reasoningEffort', self.result['run'])

    def test_conflicting_setting_or_unknown_is_rejected(self):
        self.result['run']['reasoningEffort'] = 'high'
        self.args.reasoning_effort = 'max'
        with self.assertRaisesRegex(ValueError, 'conflicts'):
            cli.confirm_reasoning(self.args, self.result, self.path)
        self.args.reasoning_effort = None
        self.args.reasoning_unknown = True
        with self.assertRaisesRegex(ValueError, 'conflicts'):
            cli.confirm_reasoning(self.args, self.result, self.path)

if __name__ == '__main__': unittest.main()
