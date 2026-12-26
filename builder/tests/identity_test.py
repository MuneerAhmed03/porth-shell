import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as xml

BUILDER = Path(__file__).resolve().parents[1]
ANDROID = '{http://schemas.android.com/apk/res/android}'


class IdentityTest(unittest.TestCase):
    def test_manifest_and_link_filters(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            main = root / 'main'
            shutil.copytree(BUILDER.parent / 'app/src/main', main)
            metadata = root / 'build.json'
            metadata.write_text(json.dumps({'identity': {
                'orientation': 'landscape', 'permissions': ['CAMERA', 'CAMERA'],
                'deepLinks': ['kitchen://', 'https://example.org'],
                'backgroundColor': '#121212'
            }}))
            subprocess.run(['python3', BUILDER / 'identity.py', metadata, main], check=True)
            manifest = xml.parse(main / 'AndroidManifest.xml')
            permissions = [p.get(ANDROID + 'name') for p in manifest.findall('uses-permission')]
            self.assertCountEqual(permissions, ['android.permission.INTERNET', 'android.permission.CAMERA'])
            activity = manifest.find('application/activity')
            self.assertEqual(activity.get(ANDROID + 'screenOrientation'), 'landscape')
            self.assertEqual([d.get(ANDROID + 'scheme') for d in activity.findall('intent-filter/data')],
                             ['kitchen', 'https'])
            self.assertIn('#121212', (main / 'res/values/colors.xml').read_text())


if __name__ == '__main__':
    unittest.main()
