"""Read-only production configuration preflight; never prints secrets or deploys services."""
import argparse
import base64
import ipaddress
import os
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent


def validate(config):
    problems = []
    if config.get('MAIL_LOGIN_ENABLED','false').lower()=='true':
        try:
            valid=len(base64.b64decode(config.get('MAIL_LOGIN_CODE_KEY',''),validate=True))==32
        except ValueError:valid=False
        if config.get('MAIL_ENABLED','false').lower()!='true' or not valid:problems.append('Email login requires enabled mail and a base64-encoded 32-byte code key')
        if config.get('MAIL_LOGIN_CODE_KEY')==config.get('MAIL_OUTBOX_KEY'):problems.append('Email login code key must be independent of the mail outbox key')
    if config.get('REGISTRATION_ENABLED','false').lower()=='true' and (config.get('TURNSTILE_ENABLED','false').lower()!='true' or not config.get('TURNSTILE_SITE_KEY') or not config.get('TURNSTILE_SECRET_KEY')):
        problems.append('Opening production registration requires configured Turnstile verification')
    for key in ['SITE_HOST', 'PREVIEW_HOST']:
        value = config.get(key, '')
        labels=value.split('.')
        try:
            ipaddress.ip_address(value)
        except ValueError:
            pass
        else:
            problems.append(key + ': use a public DNS hostname, not a literal IP address')
        if len(value)>253 or len(labels)<2 or not all(re.fullmatch(r'[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?', label) for label in labels):
            problems.append(key + ': supply a DNS hostname without a scheme, port or path')
        elif value.lower().endswith(('.invalid', '.example', '.test', '.localhost', '.example.com', '.example.org', '.example.net')):
            problems.append(key + ': replace the example hostname')
    if config.get('SITE_HOST', '').lower() == config.get('PREVIEW_HOST', '').lower():
        problems.append('Preview must have a separate origin from the site/API')
    for key in ['DB_PASSWORD', 'MYSQL_ROOT_PASSWORD', 'PREVIEW_KEY', 'BOOTSTRAP_ADMIN_PASSWORD']:
        value = config.get(key, '')
        if len(value) < 32 or len(set(value)) < 8:
            problems.append(key + ': generate a fresh random production secret (32+ characters)')
        if any(char in value for char in '\r\n$#\"\' '):
            problems.append(key + ': use a dotenv-safe random secret, for example secrets.token_hex(32)')
    if len(config.get('BOOTSTRAP_ADMIN_PASSWORD', '').encode('utf-8')) > 72:
        problems.append('BOOTSTRAP_ADMIN_PASSWORD: BCrypt maximum is 72 UTF-8 bytes')
    email = config.get('TLS_EMAIL', '')
    if email and not re.fullmatch(r'[^\s@]+@[^\s@]+\.[^\s@]+', email):
        problems.append('TLS_EMAIL: leave empty or provide a valid certificate contact email')
    try:
        subnet = ipaddress.ip_network(config.get('INGRESS_SUBNET', '172.30.91.0/24'))
        edge = ipaddress.ip_address(config.get('EDGE_IP', '172.30.91.2'))
        gate = ipaddress.ip_address(config.get('REQUEST_GATE_IP', '172.30.91.3'))
        dynamic = ipaddress.ip_network(config.get('INGRESS_DYNAMIC_RANGE', '172.30.91.128/25'))
        regex = config.get('EDGE_TRUSTED_PROXY_REGEX', r'172\.30\.91\.[23]')
        if any(address.version != 4 for address in [subnet, edge, gate, dynamic]):
            problems.append('Ingress subnet, dynamic range and edge address must use IPv4')
            return problems
        if edge not in subnet or edge in [subnet.network_address, subnet.broadcast_address]:
            problems.append('EDGE_IP must be a usable address in INGRESS_SUBNET')
        if gate not in subnet or gate in [subnet.network_address, subnet.broadcast_address, edge]:
            problems.append('REQUEST_GATE_IP must be a distinct usable address in INGRESS_SUBNET')
        if not dynamic.subnet_of(subnet) or edge in dynamic or gate in dynamic:
            problems.append('INGRESS_DYNAMIC_RANGE must exclude both fixed ingress addresses')
        exact = re.escape(str(edge))+'|'+re.escape(str(gate))
        permitted = {exact, '(?:'+exact+')'}
        if str(edge) == '172.30.91.2' and str(gate) == '172.30.91.3': permitted.add(r'172\.30\.91\.[23]')
        if regex not in permitted:
            problems.append('EDGE_TRUSTED_PROXY_REGEX must match exactly EDGE_IP and REQUEST_GATE_IP')
    except ValueError:
        problems.append('Invalid ingress subnet or edge IP address')
    return problems


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--env-file', default='.env.production')
    args = parser.parse_args()
    path = (ROOT / args.env_file).resolve()
    if not path.is_file():
        raise SystemExit('Production environment file is missing; copy .env.production.example and supply deployment values.')
    config = dict(line.strip().split('=', 1) for line in path.read_text(encoding='utf-8-sig').splitlines() if line.strip() and not line.lstrip().startswith('#') and '=' in line)
    problems = validate(config)
    if os.name == 'posix' and path.stat().st_mode & 0o077:
        problems.append('Production environment file must be private: chmod 600 ' + str(path))
    if problems:
        raise SystemExit('\n'.join(problems))
    # Remove shell overrides so the checked env file is exactly the one Compose validates.
    env = {k:v for k,v in os.environ.items() if k not in config}
    subprocess.run(['docker','compose','--env-file',str(path),'-f','compose.production.yml','config','--quiet'], cwd=ROOT, env=env, check=True)
    print('Production configuration passed. DNS, TLS issuance, server firewall, subnet conflicts and restore must still be checked on the target host.')


if __name__ == '__main__':
    main()
