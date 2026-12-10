# Home and landscape contracts (APK 7.4.7.67)

Static DEX scan (27 DEX files), not device validation. The diagnostic device runs 7.4.7.32. No version-number gate.

- classes10: VideoSeriesFeedTopTabData.tabItem has List<BookstoreTabData> generic signature; BookstoreTabData has title:String and tabType:int. Constructors have migration flag, landing enum, custom landing list, tab list and extra string; serialization constructor includes mask and marker. Filter constructor copy before consumption, preserve unknown and final tab. KMP equivalents in classes24. Existing already-built pagers may require restart.
- classes13: BottomTabBarLayout.getTabButtonList; ex7.j.a() returns BottomTabBarItemType, b() reads n:View visibility and p(boolean) updates n visibility; MyProfile is official enum. Only conceal the validated badge view, not unread state.
- classes19: CommentDialogHelper.activity, onDialogShow(String), onShowCommentDialog(h87.l,...), doShowCommentDialog(h87.l). The launch arguments are complex; never invent them. Call unique existing native bound comment action and correlate actual dialog callback. If no unique action, record missing.
- ShortSeriesLandActivity owns official landscape playback; use sensor-landscape orientation only, preserve native portrait exit.
- Main diagnostics: mine shortcut presentation groups 7 -> 0; protect original presentation when all groups are removed. The log does not prove that an unrelated message route is broken.
- Left entrance: native SlidingTabLayout header anchor and exact semantic candidates only; no coordinate guesses. Unlabelled Compose entrance still needs a verified native presentation contract.
