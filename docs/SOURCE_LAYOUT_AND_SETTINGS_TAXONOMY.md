# Source layout and settings taxonomy

> 历史目录迁移记录，文件数和分类为当时快照。现行目录、功能分类及独立导航以 [SOURCE_ARCHITECTURE.md](SOURCE_ARCHITECTURE.md)、[USER_GUIDE.md](USER_GUIDE.md) 为准。

This change separates presentation taxonomy from persisted preferences and native behavior. SettingsCatalog owns page order, section, title and icon; SettingsGroups owns stable presentation group IDs and icons. SettingsSchema keeps old display names searchable. Legacy visibility rules remain in advanced settings; page navigation remains subject to the existing custom-control master and presets preserve their behavior.

The following directories under `app/src/main/kotlin/com/yagay/xhongguo/hooks/` physically organize the existing runtime code. Kotlin package declarations are deliberately unchanged in this revision so existing references, tests and reflection contracts remain compatible. This is a source layout migration, not a JVM namespace migration.

- `core/`: 9 files
- `runtime/`: 11 files
- `hook/`: 10 files
- `discovery/`: 8 files
- `host/lifecycle/`: 9 files
- `host/navigation/`: 15 files
- `host/settings/`: 6 files
- `playback/`: 14 files
- `playback/episode/`: 4 files
- `audio/`: 6 files
- `presentation/`: 12 files
- `presentation/background/`: 4 files
- `presentation/render/`: 25 files
- `media/`: 26 files
- `quality/`: 14 files
- `timeline/`: 8 files
- `cleanup/controls/`: 22 files
- `cleanup/menus/`: 6 files
- `cleanup/navigation/`: 10 files
- `cleanup/ads/`: 10 files
- `cleanup/mutation/`: 7 files
- `cleanup/traversal/`: 11 files
- `diagnostics/`: 5 files
- `host/contracts/`: 2 files

Settings, policies and diagnostics previously at the root are also grouped into `settings/`, `settings/policy/`, `diagnostics/` and `app/`. MainHook and MainActivity retain their original paths. Preserve existing persisted keys, native role IDs, hook IDs, enum names used in persisted keys, and LSPosed entry classes. Do not rename symbols mechanically without auditing references and reflective uses.

Regression checks: SettingsSchemaTest covers classification, single membership, menu groups and search aliases; SettingsCatalogTest covers canonical page/section metadata. Full Android build and on-device verification are still required.
