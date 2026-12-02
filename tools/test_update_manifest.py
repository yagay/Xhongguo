import unittest
from create_update_manifest import signing_certificate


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


if __name__ == "__main__":
    unittest.main()
