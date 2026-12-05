# Simplified settings navigation

Seven root settings pages: playback, background and mini-player, player interface, menus, page cleanup, advertising and promotion, and module settings. Audio, detailed player controls and advanced compatibility are focused child pages. The diagnostic setting is opened from the standalone Tools tab. Short setting lists use direct rows; long lists retain accordion groups, including only two menu groups.

Page navigation now uses a separately registered `page_navigation_custom` preference. If absent, old snapshots use the old shared player control master. An actual settings update changing that master freezes the prior navigation state atomically; validation of outgoing provider requests does not invent a migration value. Existing preference keys and native role IDs are retained. Old backups retain their old shared-master semantics until explicitly separated. The independent shopping option retains compatibility with the existing mall alias.

Player presets no longer write navigation options or legacy whole-screen/toolbar toggles; existing legacy compatibility switches still have their original effects and can be disabled separately. The reset preset is explicitly named as a reset of custom controls.

The source guard now locates its three original source files recursively and rejects missing or duplicate names; its original checks are unchanged. Regression tests cover root and child navigation, group membership, legacy navigation migration, independent presets, and runtime reconciliation. Device verification remains necessary.
