#!/usr/bin/env python3
"""Fail CI if AUTO starts silently inheriting an old Hongguo profile.

This is a source contract check, not an on-device functional test.
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/kotlin/com/yagay/xhongguo"

def source(name):
    matches = sorted(SOURCE.rglob(name))
    assert len(matches) == 1, f"Expected exactly one {name}, found {matches}"
    return matches[0].read_text(encoding="utf-8")

targets = source("TargetNames.kt")
hooks = source("Hooks.kt")
capabilities = source("RuntimeCapabilities.kt")

profile = re.search(r"data class Names\(([^)]*)\)", targets)
assert profile is not None, "No independent target identity"
assert set(re.findall(r"val\s+(\w+)\s*:", profile.group(1))) == {"profileId", "packageName", "versionName"}, "Profile must contain identity only"
assert 'private val AUTO_TEMPLATE = Names("AUTO", CN_PACKAGE, "")' in targets
selector = targets.split("fun namesFor(", 1)[1].split("fun isSupported(", 1)[0]
assert "return AUTO_TEMPLATE.copy(" in selector
assert "return byVersion ?:" not in selector
assert not re.search(r"Class\.forName\(CN_73\d+\.", selector), (
    "Never discover legacy profiles by probing classes from other versions"
)
assert 'TargetNames.isUniversal(gNames)' in hooks, "Missing universal-mode guard"
assert "RuntimeCapabilities.inspect(classLoader, pkg, detected.first)" in hooks
assert "fun inspect(loader: ClassLoader" in capabilities

print("PASS: AUTO profile is independent; no legacy-version fallback")
