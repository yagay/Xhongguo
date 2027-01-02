# Xhongguo

<!-- section:intro -->
An Xposed module for Hongguo short dramas. The official repository distributes only `io.github.yagay.xhongguo`.

<!-- section:features -->
## Features
- **Playback settings:** native quality policies (default, maximum, smoothness, balanced), default speed, separate portrait/landscape video scaling, double-tap actions with a separate landscape setting, pull-to-refresh and top gestures. Landscape double-tap checks the visible player when the video ID is delayed. Landscape double taps recheck the visible player after an episode swipe.
- **Background playback and mini player (experimental):** background/lockscreen audio, system media metadata and episode controls, call/external audio interruption and recovery, in-app audio bar and video mini player. Adds early lifecycle protection for confirmed playback on first background transition. Requires device validation and host playback support.
- **Player display:** independent feed/series progress and time display; adjustable position, size, weight, color and opacity; current episode label and immersive display.
- **Interface cleanup:** top/right/work information/bottom/pause overlay controls, grouped avatar/follow controls, whole-action hide switches for favorites/likes/comments, bottom navigation, profile shortcuts and drawer, long-press and danmaku menus, independent product hotspots and automatic guide bubbles. Hide Game Center also filters the game section in the home drawer. Bottom tab filtering now starts before the first layout. The profile badge filter also supports nested tab layouts.
- **Ad and content filtering** enables 21 categories by default, including mini-game cards and splash ads. User uploads, custom video types and topic filters remain opt-in. Saved choices take precedence. Coverage varies by host version. Bottom-tab commerce filtering adds native and KMP pre-presentation coupon guards; device verification is pending.
- **Module management:** theme, density and colors, notification shortcuts, long-press settings entry (verified native popup reuse when available); framework-first settings with local cache fallback, no need to open the standalone app for daily use, double-tap modes and temporary control visibility via the native menu, settings backup/restore with preview, compatibility status, diagnostics, log export, official Hongguo download and module updates. Optional Reparo blocking takes effect after restarting Hongguo and may prevent urgent fixes.
- **Compatibility strategy:** universal-first hooks, semantic and structural discovery, fail-open for uncertain capabilities. A setting does not establish verified functionality on every device.

- **YSuite plugin entry:** declares independent settings navigation for compatible YSuite managers without changing the Hook lifecycle; device discovery remains to be verified.
- Use one switch per area to choose between hiding checked items and showing only checked items. Only the active list is shown and existing choices are retained.
- Keep independent toolbar, pause icon, Mall and message-badge settings out of filter lists and bulk actions.
- Manage newly identified long-press actions individually. Unconfigured new actions and unknown IDs stay visible.

- Long-press module entries use evidence from all native menu groups, including when the destination group is empty; unsupported parameters retain native behavior. Verified no-badge defaults come from the official external-item construction path.

- Recommend the official stable Hongguo build without pinning a version; show the installed version and runtime evidence.

- After an in-place update, offer to restart Hongguo once; Root restart requires confirmation.

<!-- section:requirements -->
## Requirements
Android 10 (API 29) or newer and a framework supporting modern libxposed API 102. Target app: `com.phoenix.read`. Actual compatibility requires device testing.

<!-- section:installation -->
## Installation
Install the official release APK, enable the module and Hongguo scope in LSPosed, and restart the target app. Enable system framework scope only as needed. Do not enable both distributions for the same scope; back up settings before switching.

<!-- section:changelog -->
## Release changelog
Bilingual release notes are synchronized from the public release, with changes, upgrade guidance and signing verification. In-app updates use the corresponding release notes.

<!-- section:links -->
## Downloads and feedback
[Public releases](https://github.com/yagay/Xhongguo-release/releases) · QQ group: 106204749

[中文](README.md)

YCommon 0.8 integration: the standalone module now exposes SDK status and opt-in language settings to the same-signed YSuite manager. Hook status is reported separately; existing Hook contracts, package identity, settings and persistence are unchanged. Device validation is pending.

## Cross-version contracts (7.5.1.32)

Home pager and KMP selection use independent dynamic contracts with fail-open behavior. See the [five-APK audit](../APK_CONTRACT_75132.md); device verification is pending.

Home response contracts are prevalidated and prioritized; Mine header guides share the filtered shortcut presentation and clear its prompt when empty. Cold-start and close-icon behavior still require device regression. See [APK contract audit](../APK_CONTRACT_75132.md).

Recognized promotion cards in the Mine shortcut row can be filtered by the Mine banner setting.

Bottom-tab coupon filtering also checks the KMP bubble model and the separate commerce popup before enqueueing.
