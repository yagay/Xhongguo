# Shared module UI layout
- Six existing destinations and all preference IDs, write transactions, Hook contracts retained.
- UiMetrics defines density; UiComponents supplies card/row/label/navigation/accordion rendering for standalone and injected SettingsSurface. Switch thumb contrast is independent of text contrast.
- Playback audio groups, background modes, timeline groups, home navigation, mine, ads, and other settings are organized by purpose. Only one accordion opens, masters precede their dependent rows and bulk actions. The controls preset panel uses the same accordion state. Counts are restricted to cleanup items. Detailed descriptions and evidence remain in info dialogs.
- Home removes duplicate client heading; tool groups separate download, configuration, diagnostics, contact and dangerous actions. Download and update dialogs use the module palette. Search uses shared rows and empty state.
- Existing host player surfaces and runtime logic intentionally not redesigned. Device measurements (font scaling, insets, orientation, color states, keyboard, dialog list contrast) still require verification.

## Unified page organization
- Keep six roots; merge audio subgroups and timeline settings; all home/navigation cleanup categories use shared expandable rows, with a separate heading for player child pages.
- One category-row renderer with distinct navigation/expand arrows, explicit icon visual size and independent touch target, shared expansion primitive for settings and runtime status.
- Counts represent configured selections, not runtime evidence; exclude group masters. Search results navigate to canonical settings. Reset includes child pages where applicable.
- Device rendering and full CI are still required for acceptance; no host hook contracts or stored keys changed.

- Accordion rows remain part of their original card: edge-to-edge header (24% accent blend) and continuous body (10% accent blend), no inner outline, radius, or exterior spacing. Presets, settings and runtime evidence use the same expanded-body primitive. Header foreground adapts to its actual blended background.

- Batch selection uses borderless trailing text actions (13sp, 48dp minimum targets) only for groups with at least three batchable cleanup items. Count badges and selection eligibility are distinct; unavailable or dependency-blocked items retain their preferences. All = full hide, none = normal, invert = selected to normal / normal to full hide; saving and no-op actions are disabled. Danmaku menu items participate, but their global disable switch does not.

- Canonical UI taxonomy: mall in bottom navigation (independent, counted but excluded from batch), refresh in playback gestures; masks in their actual top/bottom locations, pause overlay controls together; episode text in progress/playback information, brightness with system bars, module entries distinct from host shortcuts. Membership/download share a direct host-function section. Live filtering is presented under content filtering but retains its advertising master dependency. Stored keys, runtime control sections and hook behavior are unchanged. Search breadcrumbs use the same canonical group names.

- Setting rows use presentation roles rather than treating every setting identically. Routine controls omit duplicate summaries and info icons; long-press retains explanations. Values are plain trailing text, cleanup targets retain 48dp minimum height, and switch drawables have opaque checked tracks and white checked thumbs. Display is split into progress visibility, time scope, a transactional shared time-style editor, direct episode text, and system bars/brightness. Audio children hide when their parent is off without clearing preferences. Search groups results by page. Status counts use compact lines.
