# Mine page cleanup
- Two independent switches and nine individual items, default enabled. Old hide_mine_shortcuts preference remains authoritative for the shortcut group. Drawer is independent.
- Identify the right drawer by multiple known protected labels, right-aligned bounds, vertical layout, and a single exact label per row. Match full row, not label only; preserve protected entries and privacy footer. No mutation of unverified native data lists.
- Scan visible roots in the target main Activity, including focused popup roots. Coalesced layout, addView, dialog/popup, holder bind and periodic fallback. No broad scan of other applications.
- View.GONE, with reversible zero height and vertical margins for direct RecyclerView items. Restore before rebinding known holders, and restore on configuration changes. Unverified rows are skipped and logged.
- Shortcut group requires at least two aligned labels plus profile anchors. Individual cells are hidden, not the whole page.
- Native adapter/data-level filtering and actual device layout behavior still require verification with the official APK and device logs. RecyclerView item decorations or custom layouts may leave spacing.
