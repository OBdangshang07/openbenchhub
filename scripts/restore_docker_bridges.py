"""Restore missing gateway addresses on this project's existing Docker bridges.

Default is read-only. Never changes physical interfaces, default routes, firewall,
containers, network definitions, or any existing address. Refuses ambiguous state.
"""
import argparse
import datetime
import ipaddress
import json
import os
from pathlib import Path
import re
import subprocess
import sys


NETWORKS = {'openbenchhub_ingress': False, 'openbenchhub_database': True, 'openbenchhub_media': True}


def plan_recovery(networks, links, addresses):
    if len(networks) != len(NETWORKS) or {row['Name'] for row in networks} != set(NETWORKS):
        raise ValueError('Expected exactly the three existing project networks')
    plan, subnets = [], []
    for network in networks:
        name = network['Name']
        if network.get('Driver') != 'bridge' or network.get('Internal') != NETWORKS[name]:
            raise ValueError('Unexpected network driver or isolation')
        if network.get('Labels', {}).get('com.docker.compose.project') != 'openbenchhub':
            raise ValueError('Unexpected network owner')
        if not re.fullmatch(r'[0-9a-f]{64}', network['Id']):
            raise ValueError('Invalid Docker network ID')
        options = network.get('Options') or {}
        if options.get('com.docker.network.bridge.inhibit_ipv4', 'false') != 'false':
            raise ValueError('IPv4 deliberately inhibited; refuse to override')
        bridge = options.get('com.docker.network.bridge.name') or 'br-' + network['Id'][:12]
        if not re.fullmatch(r'br-[0-9a-f]{12}', bridge):
            raise ValueError('Expected an automatically named project bridge')
        link = next((row for row in links if row['ifname'] == bridge), None)
        if not link or link.get('linkinfo', {}).get('info_kind') != 'bridge':
            raise ValueError('Bridge is missing or has an unexpected type')
        configs = network.get('IPAM', {}).get('Config', [])
        if len(configs) != 1 or not configs[0].get('Gateway'):
            raise ValueError('Expected one explicit IPv4 gateway')
        subnet = ipaddress.ip_network(configs[0]['Subnet'])
        gateway = ipaddress.ip_address(configs[0]['Gateway'])
        if subnet.version != 4 or not subnet.is_private or gateway not in subnet or gateway in (subnet.network_address, subnet.broadcast_address):
            raise ValueError('Invalid gateway or subnet')
        if any(subnet.overlaps(other) for other in subnets):
            raise ValueError('Project subnets overlap')
        subnets.append(subnet)
        present = []
        for row in addresses:
            for addr in row.get('addr_info', []):
                if addr.get('family') != 'inet':
                    continue
                interface = ipaddress.ip_interface(str(addr['local']) + '/' + str(addr['prefixlen']))
                if row['ifname'] == bridge:
                    present.append(interface)
                elif interface.network.overlaps(subnet):
                    raise ValueError('Another host interface overlaps the project subnet')
        expected = ipaddress.ip_interface(str(gateway) + '/' + str(subnet.prefixlen))
        if present:
            if present != [expected]:
                raise ValueError('Existing bridge address differs; refuse to replace it')
            continue
        plan.append({'network': name, 'bridge': bridge, 'address': str(expected)})
    return plan


def apply_plan(plan, run):
    added = []
    try:
        for item in plan:
            run(['ip', 'address', 'add', item['address'], 'broadcast', '+', 'dev', item['bridge']])
            added.append(item)
    except Exception:
        for item in reversed(added):
            run(['ip', 'address', 'del', item['address'], 'dev', item['bridge']], check=False)
        raise
    return added


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    if sys.platform != 'linux' or (args.apply and os.geteuid() != 0):
        raise SystemExit('Run on the authorized Linux host; apply requires root')

    def run(command, check=True):
        return subprocess.run(command, capture_output=True, timeout=12, check=check)

    def read(command):
        return json.loads(run(command).stdout)

    plan = plan_recovery(read(['docker', 'network', 'inspect', *NETWORKS]),
                         read(['ip', '-d', '-j', 'link']), read(['ip', '-j', 'address']))
    added = apply_plan(plan, run) if args.apply else []
    print(json.dumps({'checkedAtUtc': datetime.datetime.now(datetime.timezone.utc).isoformat(),
                      'apply': args.apply, 'planned': plan, 'added': added}))


if __name__ == '__main__':
    main()
