import unittest
from create_update_manifest import signing_certificate, main, DISTRIBUTIONS
import tempfile
from pathlib import Path
import json


class SignerFormatTest(unittest.TestCase):
    a = "a" * 64
    b = "b" * 64

    def test_actual_new_build_tools_output(self):
        self.assertEqual(signing_certificate(
            "Number of signers: 1\nV2 Signer: certificate SHA-256 digest: " + self.a
            + "\nV2 Signer: public key SHA-256 digest: " + self.b), self.a)

    def test_legacy_output(self):
        self.assertEqual(signing_certificate("Signer #1 certificate SHA-256 digest: " + self.a.upper()), self.a)

    def test_same_cert_across_schemes(self):
        self.assertEqual(signing_certificate(
            "Number of signers: 1\nV2 Signer: certificate SHA-256 digest: " + self.a
            + "\nV3.1 Signer: certificate SHA-256 digest: " + self.a), self.a)

    def test_multiple_signers(self):
        for report in [
            "Number of signers: 2\nV2 Signer: certificate SHA-256 digest: " + self.a,
            "Signer #1 certificate SHA-256 digest: " + self.a
            + "\nSigner #2 certificate SHA-256 digest: " + self.a,
            "V2 Signer: certificate SHA-256 digest: " + self.a
            + "\nV3 Signer: certificate SHA-256 digest: " + self.b,
            "V2 Signer: public key SHA-256 digest: " + self.a,
            ""
        ]:
            with self.subTest(report=report):
                with self.assertRaises(ValueError):
                    signing_certificate(report)


class DistributionManifestTest(unittest.TestCase):
    def test_distinct_assets_and_wrong_package_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            cert = root / "cert.txt"
            cert.write_text("V2 Signer: certificate SHA-256 digest: " + "a" * 64)
            badging = root / "badging.txt"
            for flavor, (package, apk_name, manifest_name) in DISTRIBUTIONS.items():
                apk = root / apk_name
                apk.write_bytes(b"fixture")
                badging.write_text(f"package: name='{package}' versionCode='100000029' versionName='1.1.0-release.29'")
                main([str(badging), str(cert), str(apk), "29", flavor])
                manifest = json.loads((root / manifest_name).read_text())
                self.assertEqual(package, manifest["packageName"])
                self.assertEqual(100000029, manifest["versionCode"])
                badging.write_text("package: name='wrong' versionCode='100000029' versionName='1.1.0-release.29'")
                with self.assertRaises(AssertionError):
                    main([str(badging), str(cert), str(apk), "29", flavor])
            self.assertTrue((root / "latest.json").is_file())
            self.assertTrue((root / "latest-lsposed.json").is_file())


if __name__ == "__main__":
    unittest.main()
