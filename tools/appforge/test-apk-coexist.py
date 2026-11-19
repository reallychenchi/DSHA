"""共存包身份：相对类名、既有引用及不支持结构的显式拒绝。"""
import sys
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'app/src/appforge/assets'))
from appforge_apk_analysis import ANDROID, digest
from appforge_apk_coexist import CoexistError, identity, rewrite, target_package


class CoexistTest(unittest.TestCase):
    def info(self, data, **extra):
        return {'packageName': 'org.example.reader', 'fileSha256': digest(data), 'components': [], **extra}

    def test_relative_and_unqualified_names_preserve_original_classes(self):
        data = b'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.example.reader">
<!-- keep --> <application android:name=".ReaderApp" android:label="@string/title" android:backupAgent="Backup">
<activity android:name=".Reader" android:parentActivityName="org.example.Home" android:taskAffinity="org.example.reader.main"/>
<activity-alias android:name="Alias" android:targetActivity=".Reader"/><service android:name="org.other.Service"/>
</application></manifest>'''
        out = rewrite(data, self.info(data))
        root = ET.fromstring(out); app = root.find('application')
        self.assertEqual('org.example.reader.appforge', root.get('package'))
        self.assertEqual('org.example.reader.ReaderApp', app.get(ANDROID + 'name'))
        self.assertEqual('org.example.reader.Backup', app.get(ANDROID + 'backupAgent'))
        self.assertEqual('@string/title', app.get(ANDROID + 'label'))
        self.assertEqual('org.example.reader.Reader', app[0].get(ANDROID + 'name'))
        self.assertEqual('org.example.Home', app[0].get(ANDROID + 'parentActivityName'))
        self.assertEqual('org.example.reader.appforge.main', app[0].get(ANDROID + 'taskAffinity'))
        self.assertEqual('org.example.reader.Alias', app[1].get(ANDROID + 'name'))
        self.assertEqual('org.example.reader.Reader', app[1].get(ANDROID + 'targetActivity'))
        self.assertIn(b'<!-- keep -->', out)
        self.assertIn(b'android:name="org.other.Service"', out)

    def test_provider_shared_uid_permissions_and_instrumentation_stop_before_rewrite(self):
        data = b'<unused/>'
        for extra in [{'sharedUserId': 'org.example'}, {'split': 'feature'}, {'hasPackagePermissions': True},
                      {'hasInstrumentation': True}, {'components': [{'type': 'provider'}]}]:
            with self.assertRaisesRegex(CoexistError, 'STRUCTURE_UNSUPPORTED'):
                identity(self.info(data, **extra))

    def test_namespace_alias_and_reference_class_names_are_not_guessed(self):
        for attrs in ['xmlns:a="http://schemas.android.com/apk/res/android"',
                      'xmlns:android="http://wrong.invalid/"']:
            data = ('<manifest ' + attrs + ' package="org.example.reader"><application/></manifest>').encode()
            with self.assertRaises(CoexistError): rewrite(data, self.info(data))
        data = b'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.example.reader"><application android:name="@string/app"/></manifest>'
        with self.assertRaisesRegex(CoexistError, 'COMPONENT_UNSUPPORTED'): rewrite(data, self.info(data))

    def test_quoted_greater_than_and_single_quotes_remain_valid(self):
        data = b'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package='org.example.reader'><application android:label='A > B'><activity android:name='.Reader'/></application></manifest>'''
        out = rewrite(data, self.info(data))
        self.assertEqual('A > B', ET.fromstring(out).find('application').get(ANDROID + 'label'))
        self.assertIn(b"android:name='org.example.reader.Reader'", out)

    def test_target_is_derived_and_size_bounded(self):
        self.assertEqual('org.example.reader.appforge', target_package('org.example.reader'))
        for source in ['../../elsewhere', 'single', 'a.' + 'b' * 247]:
            with self.assertRaises(CoexistError): target_package(source)


if __name__ == '__main__': unittest.main()
