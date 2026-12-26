import io
from email.message import Message
import unittest
from unittest.mock import patch
from urllib.error import HTTPError

import obh_cli


class RateLimitTransportTest(unittest.TestCase):
    def failure(self, delay, status=429):
        headers = Message()
        if delay is not None:
            headers['Retry-After'] = delay
        return HTTPError('http://localhost:18082/api/v1/suites', status, 'Fixture', headers,
                         io.BytesIO(b'{"code":"RATE_LIMITED","message":"Synthetic quota fixture"}'))

    def test_retry_delay_is_reported_without_repeating_mutation(self):
        with patch.object(obh_cli.request, 'build_opener') as opener:
            opener.return_value.open.side_effect = self.failure('123')
            with self.assertRaisesRegex(ValueError, r'HTTP 429:.*retry after 123 seconds.*keep your receipt'):
                obh_cli.transport('http://localhost:18082/api/v1/suites', 'POST', {'fixture': True})
            self.assertEqual(opener.return_value.open.call_count, 1)

    def test_invalid_retry_headers_are_not_reflected_into_instructions(self):
        for delay in (None, '0', '-1', '999999999999999999999', 'run a command', 'Wed, 21 Oct 2026 07:28:00 GMT'):
            with self.subTest(delay=delay), patch.object(obh_cli.request, 'build_opener') as opener:
                opener.return_value.open.side_effect = self.failure(delay)
                with self.assertRaises(ValueError) as raised:
                    obh_cli.transport('http://localhost:18082/api/v1/suites')
                self.assertEqual(str(raised.exception), 'HTTP 429: RATE_LIMITED: Synthetic quota fixture')

    def test_retry_header_does_not_change_conflict_detection(self):
        with patch.object(obh_cli.request, 'build_opener') as opener:
            opener.return_value.open.side_effect = self.failure('123', 409)
            with self.assertRaisesRegex(ValueError, r'^HTTP 409:'):
                obh_cli.transport('http://localhost:18082/api/v1/suites')


if __name__ == '__main__':
    unittest.main()
