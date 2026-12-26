"""Apply explicitly reviewed source-IP blocks to Docker and host web ports only.

The private JSON file is a list of IP addresses, not subnets or shell commands.
SSH is deliberately outside the blocked ports. Removing an entry does not
silently remove an existing rule; review and delete that rule explicitly.
"""
import argparse
import ipaddress
import json
import subprocess
from pathlib import Path


def rules(address):
    binary = 'iptables' if address.version == 4 else 'ip6tables'
    for chain in ['DOCKER-USER', 'INPUT']:
        for protocol, ports in [('tcp', ['-m', 'multiport', '--dports', '80,443']), ('udp', ['--dport', '443'])]:
            yield binary, chain, ['-s', str(address), '-p', protocol, *ports, '-m', 'comment', '--comment', 'obh-incident-20261025', '-j', 'DROP']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--file', default='/etc/openbenchhub/web-blocks.json')
    parser.add_argument('--dry-run', action='store_true')
    args = parser.parse_args()
    values = json.loads(Path(args.file).read_text())
    if not isinstance(values, list) or len(values) > 1000:
        raise ValueError('Expected a bounded list of reviewed IP addresses')
    addresses = [ipaddress.ip_address(value) for value in values]
    if any(ip.is_loopback or ip.is_private or ip.is_unspecified or ip.is_multicast for ip in addresses):
        raise ValueError('Do not block internal, loopback or multicast addresses')
    count = 0
    for address in addresses:
        for binary, chain, rule in rules(address):
            if args.dry_run:
                print(json.dumps([binary, '-I', chain, '1', *rule]))
            elif subprocess.run([binary, '-C', chain, *rule], capture_output=True, timeout=5).returncode:
                subprocess.run([binary, '-I', chain, '1', *rule], check=True, timeout=5)
            count += 1
    if not args.dry_run:
        print(json.dumps({'reviewedSources': len(addresses), 'webRulesChecked': count, 'sshPortsChanged': False}))


if __name__ == '__main__':
    main()
