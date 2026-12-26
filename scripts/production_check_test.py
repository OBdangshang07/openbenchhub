"""Preflight invariants: only the fixed ingress pair is trusted; registration fails closed."""
import secrets
import unittest
from production_check import validate


class PreflightTest(unittest.TestCase):
    def config(self):
        result={key:secrets.token_hex(32) for key in ['DB_PASSWORD','MYSQL_ROOT_PASSWORD','PREVIEW_KEY','BOOTSTRAP_ADMIN_PASSWORD']}
        result.update(SITE_HOST='openbenchhub.com',PREVIEW_HOST='preview.openbenchhub.com')
        return result
    def test_defaults_accept_only_fixed_edge_and_gate(self):self.assertEqual(validate(self.config()),[])
    def test_unrestricted_proxy_pattern_rejected(self):
        for expression in ['.*',r'172\.30\.91\..*',r'172\.30\.91\.2']:
            config=self.config();config['EDGE_TRUSTED_PROXY_REGEX']=expression
            self.assertTrue(any('PROXY_REGEX' in value for value in validate(config)))
    def test_gate_must_be_distinct_and_outside_dynamic_range(self):
        for address in ['172.30.91.2','172.30.91.140','10.10.10.3']:
            config=self.config();config['REQUEST_GATE_IP']=address;self.assertTrue(validate(config))
    def test_custom_pair_requires_an_exact_literal_allowlist(self):
        config=self.config();config.update(EDGE_IP='172.30.91.4',REQUEST_GATE_IP='172.30.91.5',EDGE_TRUSTED_PROXY_REGEX=r'172\.30\.91\.4|172\.30\.91\.5')
        self.assertEqual(validate(config),[])
    def test_registration_cannot_open_without_challenge_configuration(self):
        config=self.config();config['REGISTRATION_ENABLED']='true';self.assertTrue(validate(config))
        config.update(TURNSTILE_ENABLED='true',TURNSTILE_SITE_KEY='synthetic-public',TURNSTILE_SECRET_KEY='synthetic-private')
        self.assertEqual(validate(config),[])
    def test_email_login_requires_mail_and_independent_key(self):
        import base64
        config=self.config();config['MAIL_LOGIN_ENABLED']='true';self.assertTrue(validate(config))
        code=base64.b64encode(secrets.token_bytes(32)).decode();config.update(MAIL_ENABLED='true',MAIL_LOGIN_CODE_KEY=code,MAIL_OUTBOX_KEY=code);self.assertTrue(validate(config))
        config['MAIL_OUTBOX_KEY']=base64.b64encode(secrets.token_bytes(32)).decode();self.assertEqual(validate(config),[])


if __name__=='__main__':unittest.main()
