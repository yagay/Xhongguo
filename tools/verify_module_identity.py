"""Validate both distribution identities from source and actual packaged APKs."""
import argparse
from pathlib import Path
import re
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
NAMESPACE = "com.yagay.xhongguo"
ENTRY = NAMESPACE + ".MainHook"
PACKAGES = {"original": NAMESPACE, "lsposed": "io.github.yagay.xhongguo"}

def scope(package):
    return {package, "android", "com.phoenix.read"}

def verify_source():
    gradle = (APP / "build.gradle").read_text()
    assert re.search(r"namespace\s+['\"]" + re.escape(NAMESPACE) + r"['\"]", gradle)
    for flavor, package in PACKAGES.items():
        assert re.search(r"\b" + flavor + r"\s*\{[^}]*applicationId\s+['\"]" + re.escape(package) + r"['\"]", gradle)
        assert scope(package) == set((APP / f"src/{flavor}/resources/META-INF/xposed/scope.list").read_text().splitlines())
    manifest = (APP / "src/main/AndroidManifest.xml").read_text()
    assert '${applicationId}.settings' in manifest
    assert '${applicationId}.update_files' in manifest
    xposed = APP / "src/main/resources/META-INF/xposed"
    assert not (xposed / "scope.list").exists(), "Shared scope would merge both identities"
    assert (xposed / "java_init.list").read_text().strip() == ENTRY
    props = (xposed / "module.prop").read_text()
    assert "minApiVersion=102" in props and "targetApiVersion=102" in props
    assert (APP / "src/main/assets/xposed_init").read_text().strip() == ENTRY
    from verify_brand_identity import verify
    verify()

def verify_apk(apk, package, aapt):
    with zipfile.ZipFile(apk) as z:
        assert z.read("META-INF/xposed/java_init.list").decode().strip() == ENTRY
        props = z.read("META-INF/xposed/module.prop").decode()
        assert "minApiVersion=102" in props and "targetApiVersion=102" in props, "Invalid packaged API 102 metadata"
        assert scope(package) == set(z.read("META-INF/xposed/scope.list").decode().splitlines()), "Packaged scope mismatch"
        assert "AndroidManifest.xml" in z.namelist() and "classes.dex" in z.namelist()
    badging = subprocess.check_output([aapt, "dump", "badging", str(apk)], text=True)
    assert re.search(r"^package: name='" + re.escape(package) + r"'", badging, re.M), "APK package mismatch"
    xml = subprocess.check_output([aapt, "dump", "xmltree", str(apk), "AndroidManifest.xml"], text=True)
    for authority in (package + ".settings", package + ".update_files"):
        assert '"' + authority + '"' in xml, f"Missing authority {authority}"
    for other in set(PACKAGES.values()) - {package}:
        assert '"' + other + '.settings"' not in xml, "Wrong provider identity"
    assert NAMESPACE + ".MainActivity" in xml, "Shared activity class mismatch"
    print(f"Verified {apk.name}: {package}")

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", action="store_true")
    parser.add_argument("--build-type", choices=["debug", "release"], default="debug")
    parser.add_argument("--aapt")
    args = parser.parse_args()
    verify_source()
    if args.apk:
        assert args.aapt, "--aapt required for package and authority verification"
        for flavor, package in PACKAGES.items():
            folder = APP / "build/outputs/apk" / flavor / args.build_type
            apks = list(folder.glob("*.apk"))
            assert len(apks) == 1, f"Expected one APK for {flavor}/{args.build_type}, got {apks}"
            verify_apk(apks[0], package, args.aapt)
    print("Both distribution identities verified")
