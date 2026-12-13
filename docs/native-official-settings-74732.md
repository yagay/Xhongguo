# Official settings evidence — 7.4.7.32 (74732)

Inspected user-supplied APK, manifest package `com.phoenix.read`, versionName 7.4.7.32, versionCode 74732.
SHA-256: `741f72f373f7335deca98d26cbc5dc776929bfd7fc730b59008f75b3f9676b58`.

- classes18.dex: SettingsActivity.onCreate creates SettingsActivity$d, sets ConcatAdapter, calls c1/d1 (List-returning producer accepting native recycler adapter), and passes the original result to K2(List, boolean).
- classes18.dex: SettingsActivity$d.onCreateViewHolder creates fo6.d (ViewGroup, boolean); SettingsActivity$c overrides getItemOffsets(Rect, View, RecyclerView, State).
- classes27.dex: fo6.d.onBind(Object,int) casts to fo6.e; field e feeds the title TextView. fo6.b.onClick obtains getBoundData, dispatches field o (fo6.a.b(View,fo6.e,int)) with the native adapter position.
- classes2.dex: native recycler adapter onBindViewHolder(AbsRecyclerViewHolder,int) calls setBoundData and onBind; K2 copies the original list and notifies.
- classes18.dex: dh4.n extends fo6.e; its clear-cache observer dh4.l reads stored field x and calls notifyItemChanged(x). Other rows also subclass fo6.e (dh4.c1, dh4.i, etc.).
- classes27.dex: ho6.a maintains separate settings groups and applies group metadata. Removing rows from a returned list without updating all consumers can corrupt native index and group semantics.

Implementation uses dynamic DEX proof and runtime ownership, not these obfuscated class names as fixed hook targets. Model titles are display metadata only. The full official list is retained and only verified row holders collapse; recycling restores layout. Unknown or ambiguous identities stay visible. APK updates invalidate version-scoped identities rather than silently reuse stale obfuscated IDs. Device-level presentation, spacing and accessibility still require a real-host test.
