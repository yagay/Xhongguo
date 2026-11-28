# Main to test feature inventory

Compared main 34d40b2890cc94a69ebd76ab5964d0f9a23cbbee and test 2ea74aef44349119ba326c452575c0e633501db3.

- Settings schema and preference keys: the original non-entitlement feature families remain in test: status/navigation bars, playback controls, episode controls, progress, pause restore, refresh, top gesture, default speed, quality, double tap comments, OLED, notification shortcut, native settings entry, download configuration, mall, Mine shortcuts, ad cleanup, media playback and in-app mini player. In-app modes are combined in a mode picker; these are not removed.
- The main ad-block key is a historical storage key, now superseded by hide_all_ads and its categories.
- Legacy TargetNames mappings for CN 7.3.1.32, 7.3.2.32, 7.3.3.18 and overseas 7.3.1.32 moved to LegacyTargetProfiles; they remain selected by exact version plus class presence.
- Main pause/episode-end/icon routes were replaced by the 7.4.2.32 native implementation. Restore the legacy branches only for selected legacy profiles, with unique runtime signature checks and independent category gates. Do not blindly intercept all overloads or swallow unknown request callbacks.
- Old RecyclerView constructor/bind scan and TTVideoEngine transport hooks were superseded by native-recycler-bind, NativePlaybackHooks and session coordination; no duplicate hooks are added.
- Old hand-built panel, styling, watermark, and original entry names were replaced by shared SettingsSurface and updated module identity. The settings footer fallback still exists.
- The only absent original visible feature keys are vip_unlock and vip_icon. The former fabricated paid account/entitlement state; it is not restored. The latter was read and toggled in main but had no independent behavioral consumer in Hooks.kt; do not reintroduce a dead switch.
- Feature visibility is now always on; unsupported features remain labeled. An existing UI entry or matching signature is not proof of device functionality. No claim of full behavior parity on 7.4.2.32 or old releases without real device testing.
