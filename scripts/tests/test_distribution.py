"""Downstream identity and release invariants, no Android SDK or credentials needed."""
from pathlib import Path
import plistlib
import re
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[2]
PACKAGE = 'com.baimoqilin.aether'
IOS_BUNDLE = 'top.ktwo.twoagent'
GITHUB = 'https://github.com/kktwo2923-creator/Pi-Agent'


class DistributionTest(unittest.TestCase):
    def test_android_variants_do_not_share_authorities(self):
        gradle = (ROOT / 'app/build.gradle.kts').read_text()
        self.assertIn(f'applicationId = "{PACKAGE}"', gradle)
        suffixes = [''] + re.findall(r'applicationIdSuffix = "([^"]+)"', gradle)
        self.assertEqual(set(suffixes), {'', '.nightly', '.debug', '.showcase'})
        app = ET.parse(ROOT / 'app/src/main/AndroidManifest.xml').find('application')
        ns = '{http://schemas.android.com/apk/res/android}'
        keys = [p.attrib[ns + 'authorities'] for p in app.findall('provider')]
        keys += [a.attrib[ns + 'taskAffinity'] for a in app.findall('activity') if ns + 'taskAffinity' in a.attrib]
        self.assertTrue(keys and all(k.startswith('${applicationId}.') for k in keys))
        self.assertEqual(len({k.replace('${applicationId}', PACKAGE+s) for k in keys for s in suffixes}),
                         len(keys) * len(suffixes))

    def test_ios_group_matches_file_provider_and_version(self):
        ios = ROOT / 'iosApp'
        config = (ios / 'Configuration/Base.xcconfig').read_text()
        self.assertIn('PRODUCT_BUNDLE_IDENTIFIER = ' + IOS_BUNDLE, config)
        group = 'group.' + IOS_BUNDLE
        entitlements = plistlib.loads((ios / 'Aether.entitlements').read_bytes())
        provider = plistlib.loads((ios / 'FileProvider/Info.plist').read_bytes())
        self.assertEqual(entitlements['com.apple.security.application-groups'], [group])
        self.assertEqual(provider['NSExtension']['NSExtensionFileProviderDocumentGroup'], group)
        gradle = (ROOT / 'app/build.gradle.kts').read_text()
        code = re.search(r'versionCode = (\d+)', gradle)[1]
        version = re.search(r'\?: "(\d+\.\d+\.\d+)"', gradle)[1]
        self.assertIn(f'CURRENT_PROJECT_VERSION = {code}\n', config)
        self.assertIn(f'MARKETING_VERSION = {version}\n', config)

    def test_download_buttons_and_downstream_notices(self):
        for name in ('README.md', 'README_zh.md'):
            content = (ROOT / name).read_text()
            self.assertIn(GITHUB + '/releases', content)
            self.assertNotIn('Zhou-Shilin/Aether/releases', content)
            self.assertIn('Zhou-Shilin/Aether', content)
            self.assertIn('GPL-3.0', content)
        self.assertTrue((ROOT / 'docs/PRIVACY.md').is_file())

    def test_chat_shelf_locales(self):
        base = ROOT / 'shared/src/commonMain/composeResources'
        def strings(locale):
            values = ET.parse(base / locale / 'chat_shelf.xml').getroot()
            self.assertTrue(all((e.text or '').strip() for e in values))
            return {e.attrib['name'] for e in values}
        required = strings('values')
        self.assertIn('shelf_title', required)
        for folder in ('values-zh-rCN', 'values-ru', 'values-fa'):
            self.assertEqual(strings(folder), required)


if __name__ == '__main__':
    unittest.main()
