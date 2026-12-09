#!/usr/bin/env python3
"""Build public metadata from the verified signed APK, not private source files."""
import hashlib
import json
import os
import pathlib
import re
import sys

def signing_certificate(report):
    """Accept legacy and scheme-labelled apksigner output, not public-key hashes.

    The caller must have already checked the exit status of apksigner verify.
    Repeated copies of the same certificate across signature schemes are OK;
    multiple signers or different certificates remain unsupported.
    """
    count = re.findall(r"^\s*Number of signers:\s*(\d+)\s*$", report, re.M)
    if any(int(n) != 1 for n in count):
        raise ValueError("expected exactly one verified signer")
    matches = re.findall(
        r"^\s*(?:V\d+(?:\.\d+)?\s+)?Signer(?:\s+#(\d+))?(?::)?\s+certificate SHA-256 digest:\s*([a-fA-F0-9]{64})\s*$",
        report, re.M | re.I)
    if any(index and int(index) != 1 for index, _ in matches):
        raise ValueError("multiple signer indices")
    certs = {digest.lower() for _, digest in matches}
    if len(certs) != 1:
        raise ValueError("expected exactly one distinct verified signing certificate")
    return certs.pop()


DISTRIBUTIONS = {
    "original": ("com.yagay.xhongguo", "Xhongguo-release.apk", "latest.json"),
    "lsposed": ("io.github.yagay.xhongguo", "Xhongguo-lsposed-release.apk", "latest-lsposed.json"),
}


def main(argv):
    badging_path, signer_path, apk_path, run, *flavor_arg = argv
    flavor = flavor_arg[0] if flavor_arg else "original"
    expected_package, expected_apk, manifest_name = DISTRIBUTIONS[flavor]
    assert re.fullmatch(r"[1-9][0-9]{0,7}", run), "invalid release sequence"
    apk = pathlib.Path(apk_path)
    badging = pathlib.Path(badging_path).read_text(encoding="utf-8")
    signer = pathlib.Path(signer_path).read_text(encoding="utf-8")
    match = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    assert match, "missing package identity"
    package, code, version = match.groups()
    assert package == expected_package, "wrong distribution package"
    assert apk.name == expected_apk, "wrong distribution asset name"
    override = os.environ.get("XHONGGUO_VERSION_CODE")
    expected_code = int(override) if override is not None else 100000000 + int(run)
    assert 100000000 < expected_code <= 2100000000, "invalid signed versionCode"
    assert int(code) == expected_code, "APK versionCode differs from assigned build code"
    assert version == "1.1.0-release." + run
    cert = signing_certificate(signer)
    assert 0 < apk.stat().st_size <= 67108864
    sha = hashlib.sha256()
    with apk.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            sha.update(chunk)
    manifest = dict(packageName=package, versionName=version, versionCode=int(code), tag="v"+version,
                    channel="release", size=apk.stat().st_size, sha256=sha.hexdigest(),
                    signerSha256=cert, notes="正式发布版，已完成构建与签名校验。")
    (apk.parent / manifest_name).write_text(json.dumps(manifest, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")


if __name__ == "__main__":
    main(sys.argv[1:])
