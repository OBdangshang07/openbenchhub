"""Isolated regressions for refusing capacity failures before the backup entry point."""
import contextlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import backup_capacity_check as guard
import install_operations


class CapacityTests(unittest.TestCase):
    def test_exact_capacity_boundary(self):
        needed=guard.capacity_report(100,200,0)['requiredBytes']
        self.assertEqual(guard.capacity_report(100,200,needed)['status'],'READY')
        self.assertEqual(guard.capacity_report(100,200,needed-1)['status'],'INSUFFICIENT_SPACE')

    def test_expanded_files_and_write_reserve_are_included(self):
        report=guard.capacity_report(4*guard.GIB,20*guard.MIB,10*guard.GIB)
        self.assertEqual(report['requiredBytes'],6*guard.GIB+104*guard.MIB)

    def test_negative_measurements_rejected(self):
        with self.assertRaises(ValueError):guard.capacity_report(-1,0,0)

    def test_measurement_failure_is_not_reported_as_ready(self):
        with patch.object(guard,'check',side_effect=RuntimeError('private value')),patch('sys.argv',['guard']),contextlib.redirect_stderr(io.StringIO()) as log:
            self.assertEqual(guard.main(),75)
            self.assertNotIn('private value',log.getvalue())

    def test_low_space_still_rejected_when_status_cannot_be_written(self):
        with patch.object(guard,'check',return_value=guard.capacity_report(100,100,0)),patch.object(guard.os,'open',side_effect=OSError('full')),patch('sys.argv',['guard','--state-file',str(Path(tempfile.gettempdir())/'obh-guard-test.json')]),contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(guard.main(),75)

    def test_wrapper_installs_once_before_backup_and_preserves_original(self):
        anchor='python3 scripts/maintenance.py --compose-file compose.production.yml --env-file /opt/openbenchhub/shared/production.env --project-name openbenchhub backup'
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);release=root/'release';shared=root/'shared';(release/'scripts').mkdir(parents=True)
            (release/'scripts/backup_capacity_check.py').write_text('# guard\n')
            wrapper=root/'backup';original='#!/bin/bash\nset -eu\n'+anchor+'\n';wrapper.write_text(original)
            for _ in range(2):install_operations.install_capacity_guard(release,shared,wrapper)
            lines=wrapper.read_text().splitlines();marker='python3 /opt/openbenchhub/shared/maintenance/backup_capacity_check.py'
            self.assertEqual(lines.count(marker),1)
            self.assertLess(lines.index(marker),lines.index(anchor))
            self.assertEqual((shared/'maintenance/backup-wrapper.before-capacity-guard').read_text(),original)

    def test_customized_wrapper_is_not_overwritten(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);wrapper=root/'backup';wrapper.write_text('# custom\n')
            with self.assertRaises(ValueError):install_operations.install_capacity_guard(root,root/'shared',wrapper)
            self.assertEqual(wrapper.read_text(),'# custom\n')


if __name__=='__main__':unittest.main()
