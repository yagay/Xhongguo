import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('sync_lsposed', Path(__file__).with_name('sync-lsposed.py'))
sync = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sync)


class SyncTest(unittest.TestCase):
    def test_tag(self):
        self.assertEqual('v1.1.0-release.29', sync.checked_tag('v1.1.0-release.29'))
        for tag in ('../main', '--help', 'v1.1.0-test.29', 'v1.1.0-release.0', 'v1.1.0-release.29\n'):
            with self.assertRaises(ValueError):
                sync.checked_tag(tag)

    def test_verified_variant(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / sync.APK_NAME
            apk.write_bytes(b'published fixture')
            tag = 'v1.1.0-release.29'
            badge = "package: name='io.github.yagay.xhongguo' versionCode='100000029' versionName='1.1.0-release.29'"
            sig = 'V2 Signer: certificate SHA-256 digest: ' + sync.PINNED_CERT
            manifest = dict(packageName=sync.PACKAGE, versionName=tag[1:], versionCode=100000029,
                            tag=tag, channel='release', size=apk.stat().st_size, sha256=sync.digest(apk),
                            signerSha256=sync.PINNED_CERT)
            self.assertEqual((100000029, tag[1:]), sync.verify_metadata(tag, badge, sig, manifest, apk))
            for bad in (badge.replace(sync.PACKAGE, 'com.yagay.xhongguo'), badge + '\napplication-debuggable'):
                with self.assertRaises(ValueError):
                    sync.verify_metadata(tag, bad, sig, manifest, apk)
            with self.assertRaises(ValueError):
                sync.verify_metadata(tag, badge, sig.replace(sync.PINNED_CERT, 'b'*64), manifest, apk)
            with self.assertRaises(ValueError):
                sync.verify_metadata(tag, badge, sig, dict(manifest, sha256='0'*64), apk)

    def test_release_version_code_matches_signed_apk_not_tag_sequence(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / sync.APK_NAME
            apk.write_bytes(b'published fixture')
            tag, code = 'v1.1.0-release.37', 297073108
            badge = f"package: name='{sync.PACKAGE}' versionCode='{code}' versionName='{tag[1:]}'"
            sig = 'V2 Signer: certificate SHA-256 digest: ' + sync.PINNED_CERT
            manifest = dict(packageName=sync.PACKAGE, versionName=tag[1:], versionCode=code,
                            tag=tag, channel='release', size=apk.stat().st_size, sha256=sync.digest(apk),
                            signerSha256=sync.PINNED_CERT)
            self.assertEqual((code, tag[1:]), sync.verify_metadata(tag, badge, sig, manifest, apk))
            with self.assertRaises(ValueError):
                sync.verify_metadata(tag, badge, sig, dict(manifest, versionCode=100000037), apk)
            with self.assertRaises(ValueError):
                sync.verify_metadata(tag, badge, sig, dict(manifest, versionCode=str(code)), apk)
            with self.assertRaises(ValueError):
                sync.verify_metadata(tag, badge.replace(tag[1:], '1.1.0-release.36'), sig, manifest, apk)
            for invalid_code in (0, 2147483648):
                with self.assertRaises(ValueError):
                    sync.verify_metadata(tag, badge.replace(str(code), str(invalid_code)), sig,
                                         dict(manifest, versionCode=invalid_code), apk)

    def test_asset_plan_is_idempotent(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / sync.APK_NAME
            apk.write_bytes(b'fixture')
            checksum = Path(tmp) / 'SHA256SUMS.txt'
            checksum.write_text('fixture')
            asset = dict(name=apk.name, state='uploaded', digest='sha256:'+sync.digest(apk))
            self.assertEqual([checksum], sync.asset_plan([asset], [apk, checksum], lambda _: apk))
            self.assertEqual([], sync.asset_plan([asset], [apk], lambda _: apk))
            with self.assertRaises(ValueError):
                sync.asset_plan([dict(asset, digest='sha256:bad')], [apk], lambda _: apk)
            with self.assertRaises(ValueError):
                sync.exact_uploaded_asset({'assets':[]}, apk.name)

    def test_docs(self):
        sync.verify_bilingual_docs()


if __name__ == '__main__':
    unittest.main()
