#!/usr/bin/env python3
"""Check every tracked UTF-8 source, document, test and build configuration.

The two legacy filename literals are confined to the migration boundary.
The checker itself necessarily contains the forbidden spelling. Legal notices
are not automatically rewritten or stripped.
"""
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
PATTERN = re.compile(r"kejiyu|科技鱼", re.I)
MIGRATION = "app/src/main/kotlin/com/yagay/xhongguo/settings/SettingsFileMigration.kt"
SELF = "tools/verify_brand_identity.py"
ALLOWED = {
    'private const val LEGACY_ORIGINAL = "lspilot_kejiyu"',
    'private const val LEGACY_LSPOSED = "lspilot_kejiyu_lsposed"',
}


def verify():
    tracked = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).decode().split("\0")
    errors = []
    checked = 0
    for name in tracked:
        if not name or name == SELF:
            continue
        if PATTERN.search(name):
            errors.append(name + ": legacy brand in path")
        path = ROOT / name
        if not path.is_file():
            continue
        raw = path.read_bytes()
        if b"\0" in raw:
            continue
        try:
            lines = raw.decode("utf-8-sig").splitlines()
        except UnicodeDecodeError:
            continue
        checked += 1
        for number, line in enumerate(lines, 1):
            if PATTERN.search(line) and not (name == MIGRATION and line.strip() in ALLOWED):
                errors.append(f"{name}:{number}: legacy brand outside migration boundary")
    if errors:
        raise AssertionError("\n".join(errors) + "\nReview all matches; preserve required legal attribution.")
    print(f"PASS: checked {checked} tracked UTF-8 files; legacy identifiers limited to migration and guard")


if __name__ == "__main__":
    verify()
