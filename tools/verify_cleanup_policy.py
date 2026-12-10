#!/usr/bin/env python3
"""Regression guard for the migrated legacy recognizers.
Not a proof of native role correctness: APK/device checks remain required.
"""
from pathlib import Path
import re
import sys
ROOT = Path(__file__).resolve().parents[1] / "app/src/main/kotlin/com/yagay/xhongguo/hooks/cleanup"
RULES = {
    "controls/NativeControlRecognition.kt": [r"getLocationOnScreen", r"widthDp", r"heightDp", r"GradientDrawable"],
    "controls/SeriesToolbarController.kt": [r"getLocationOnScreen", r"contentEvidence", r"heightDp"],
    "navigation/RefreshControlCleaner.kt": [r"isRefreshText", r"texts\("],
    "navigation/LegacyBottomNavigationCleaner.kt": [r"matchedByText", r"structuralSlots", r"hitCount"],
    "navigation/HomeTopTabPolicy.kt": [r"labels\[tab\.label"],
    "navigation/NativeBottomTabCleaner.kt": [r"known\s*\?:\s*observed"],
}
errors = []
for file, patterns in RULES.items():
    source = (ROOT / file).read_text(encoding="utf-8")
    for number, line in enumerate(source.splitlines(), 1):
        if line.strip().startswith("//"):
            continue
        for pattern in patterns:
            if re.search(pattern, line):
                errors.append(f"{file}:{number}: deprecated cleanup inference {pattern}")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print("PASS: migrated legacy recognition has no listed text/geometry fallback; runtime coverage still requires device evidence")
