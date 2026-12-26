"""Safety and idempotence checks; no real interfaces or Docker services touched."""
import copy
import unittest
from restore_docker_bridges import NETWORKS, apply_plan, plan_recovery


class BridgeRecoveryTest(unittest.TestCase):
    def setUp(self):
        self.networks, self.links, self.addresses = [], [], [
            {'ifname': 'eth0', 'addr_info': [{'family': 'inet', 'local': '10.0.49.7', 'prefixlen': 24}]}]
        for index, (name, internal) in enumerate(NETWORKS.items(), start=1):
            ident = str(index) * 64
            bridge = 'br-' + ident[:12]
            self.networks.append({'Name': name, 'Id': ident, 'Driver': 'bridge', 'Internal': internal,
                'Labels': {'com.docker.compose.project': 'openbenchhub'}, 'Options': {},
                'IPAM': {'Config': [{'Subnet': f'172.{index + 17}.0.0/16', 'Gateway': f'172.{index + 17}.0.1'}]}})
            self.links.append({'ifname': bridge, 'linkinfo': {'info_kind': 'bridge'}})

    def test_missing_gateways_restore_only_owned_bridges(self):
        plan = plan_recovery(self.networks, self.links, self.addresses)
        calls = []
        apply_plan(plan, lambda args, **kwargs: calls.append(args))
        self.assertEqual(len(calls), 3)
        self.assertTrue(all(args[:3] == ['ip', 'address', 'add'] and args[-1].startswith('br-') for args in calls))
        self.assertFalse(any('eth0' in args for args in calls))
        self.assertEqual(self.addresses[0]['addr_info'][0]['local'], '10.0.49.7')

    def test_second_run_is_noop(self):
        for item in plan_recovery(self.networks, self.links, self.addresses):
            local, prefix = item['address'].split('/')
            self.addresses.append({'ifname': item['bridge'], 'addr_info': [
                {'family': 'inet', 'local': local, 'prefixlen': int(prefix)}]})
        self.assertEqual(plan_recovery(self.networks, self.links, self.addresses), [])

    def test_existing_address_never_replaced(self):
        self.addresses.append({'ifname': self.links[-1]['ifname'], 'addr_info': [
            {'family': 'inet', 'local': '192.168.9.1', 'prefixlen': 24}]})
        with self.assertRaises(ValueError):
            plan_recovery(self.networks, self.links, self.addresses)

    def test_unowned_or_nonbridge_network_rejected(self):
        for change in [{'Labels': {}}, {'Driver': 'macvlan'}, {'Internal': True},
                       {'Options': {'com.docker.network.bridge.inhibit_ipv4': 'true'}}]:
            networks = copy.deepcopy(self.networks)
            networks[0].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                plan_recovery(networks, self.links, self.addresses)

    def test_host_subnet_collision_rejected(self):
        self.networks[-1]['IPAM']['Config'] = [{'Subnet': '10.0.49.0/24', 'Gateway': '10.0.49.2'}]
        with self.assertRaises(ValueError):
            plan_recovery(self.networks, self.links, self.addresses)

    def test_rollback_removes_only_addresses_added_by_this_attempt(self):
        plan = plan_recovery(self.networks, self.links, self.addresses)
        calls = []
        def run(args, **kwargs):
            calls.append(args)
            if len(calls) == 2:
                raise RuntimeError('Simulated kernel refusal')
        with self.assertRaises(RuntimeError):
            apply_plan(plan, run)
        self.assertEqual(calls[-1], ['ip', 'address', 'del', plan[0]['address'], 'dev', plan[0]['bridge']])
        self.assertEqual(len(calls), 3)


if __name__ == '__main__':
    unittest.main()
