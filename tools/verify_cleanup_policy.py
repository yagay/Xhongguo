#!/usr/bin/env python3
"""Regression guard for the migrated legacy recognizers.
Not a proof of native role correctness: APK/device checks remain required.
"""
from pathlib import Path
import re
import sys
ROOT = Path(__file__).resolve().parents[1] / "app/src/main/kotlin/com/yagay/xhongguo/hooks"
RULES = {
    "cleanup/controls/NativeControlRecognition.kt": [r"getLocationOnScreen", r"widthDp", r"heightDp", r"GradientDrawable"],
    "cleanup/controls/SeriesToolbarController.kt": [r"getLocationOnScreen", r"contentEvidence", r"heightDp"],
    "cleanup/navigation/RefreshControlCleaner.kt": [r"isRefreshText", r"texts\("],
    "cleanup/navigation/LegacyBottomNavigationCleaner.kt": [r"matchedByText", r"structuralSlots", r"hitCount"],
    "cleanup/navigation/HomeTopTabPolicy.kt": [r"labels\[tab\.label"],
    "cleanup/navigation/NativeBottomTabCleaner.kt": [r"known\s*\?:\s*observed"],
    "cleanup/navigation/VideoDoubleTapDispatch.kt": [r"nodeLabels", r"callOnClick", r"performClick"],
    "host/navigation/NativeNavigationIndex.kt": [r"nodeLabels", r"contentDescription", r"TextView", r"\.text\b"],
    "host/navigation/NativeNavigationController.kt": [r"hasExactText", r"TextView", r"contentDescription"],
    # Explicit exception for the user-requested episode-label compatibility route.
    # Keep broad scans and text-only recognition forbidden for other cleaners.
    "cleanup/controls/SeriesEpisodeLabel.kt": [r"UiTraversalEngine\.collect"],
    "cleanup/navigation/MineUiCleaner.kt": [r"TextView", r"getLocationOnScreen", r"collectVisibleText", r"adLabel\("],
    "cleanup/controls/PlayerGuideCleaner.kt": [r"label\(anchor\)", r"PlayerGuidePolicy\.popupKind\("],
    "media/MediaMetadataRepository.kt": [r"NativeMediaInfo\.read\("],
    "host/settings/HostSettingsEntryController.kt": [r"nativeMenuLabels", r"isNativeVideoMenuPanel", r"injectLongPressMenuRoot"],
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
