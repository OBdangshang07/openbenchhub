import unittest
from obh_cli import safe_name


class UnicodeFilesTest(unittest.TestCase):
    def test_human_filenames_are_supported(self):
        for name in ['中文说明.md', '网页作品.HTML', 'my example.zip']:
            self.assertEqual(safe_name(name), name)

    def test_paths_headers_controls_and_windows_devices_are_rejected(self):
        for name in ['../x.html', 'a\\b.txt', 'x\r\nX-Foo:bar.txt', 'bad".html', 'CON.txt', 'LPT1.html', 'x\u202e.txt', ' x.txt', 'x.']:
            with self.subTest(name=name), self.assertRaises(ValueError):
                safe_name(name)
