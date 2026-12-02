#!/usr/bin/env python3
"""Build public metadata from the verified signed APK, not private source files."""
import hashlib
import json
import pathlib
import re
import sys

badging_path, signer_path, apk_path, run = sys.argv[1:]
assert re.fullmatch(r"[1-9][0-9]{0,7}", run), "invalid release sequence"
apk = pathlib.Path(apk_path)
badging = pathlib.Path(badging_path).read_text(encoding="utf-8")
signer = pathlib.Path(signer_path).read_text(encoding="utf-8")
match = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
assert match, "missing package identity"
package, code, version = match.groups()
assert package == "com.yagay.xhongguo"
assert int(code) == 100000000 + int(run)
assert version == "1.1.0-release." + run
certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$", signer, re.M)
assert len(certs) == 1, "expected exactly one verified signing certificate"
assert 0 < apk.stat().st_size <= 67108864
sha = hashlib.sha256()
with apk.open("rb") as stream:
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        sha.update(chunk)
manifest = dict(packageName=package, versionName=version, versionCode=int(code), tag="v"+version,
                channel="release", size=apk.stat().st_size, sha256=sha.hexdigest(),
                signerSha256=certs[0].lower(), notes="正式发布版，已完成构建与签名校验。")
(apk.parent / "latest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
