# Shared module UI layout
- Six existing destinations and all preference IDs, write transactions, Hook contracts retained.
- UiMetrics defines density; UiComponents supplies card/row/label/navigation/accordion rendering for standalone and injected SettingsSurface. Switch thumb contrast is independent of text contrast.
- Playback audio groups, background modes, timeline groups, home navigation, mine, ads, and other settings are organized by purpose. Only one accordion opens, masters precede their dependent rows and bulk actions. The controls preset panel uses the same accordion state. Counts are restricted to cleanup items. Detailed descriptions and evidence remain in info dialogs.
- Home removes duplicate client heading; tool groups separate download, configuration, diagnostics, contact and dangerous actions. Download and update dialogs use the module palette. Search uses shared rows and empty state.
- Existing host player surfaces and runtime logic intentionally not redesigned. Device measurements (font scaling, insets, orientation, color states, keyboard, dialog list contrast) still require verification.
