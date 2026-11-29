# Mandatory feature and Hook contract rules
- Stable feature ID = persisted preference key. Preserve IDs and migrate only explicitly. All UI and persisted settings are exported automatically.
- Stable route ID = semantic technical role. Register with HookBindingAudit, add FeatureTraceCatalog mapping and anchors. Do not use obfuscated names as IDs.
- Record discovery/match/register/trigger/effect separately. APPLIED requires actual local effect or verified native dispatch. Record missing/blocked/error/restoration/isolation where relevant. No observation is not failure.
- Prefer stable SDK, verified reflection, bounded DEX semantic discovery. Fingerprint caches, revalidate loaded classes, reject ambiguous candidates. Never install arbitrary guessed hooks or auto-patch code from logs.
- Record code-defined signatures/roles only. No credentials, URLs, titles, raw user/video identities, payloads, arbitrary error messages.
- Every feature change must include tests, dedicated effect/failure instrumentation and contract metadata. Existing UI/settings and working fallback paths must be preserved.
- ZIP: FEATURE_MANIFEST.json, FEATURES.txt, features/<package>/*.json; per-process snapshots are bounded and kept separate from rotating log tails. Old reports retained. Registration-only/unmapped routes remain explicitly unresolved.
- New APK workflow: compare anchors, inspect changed bytecode, refine query, validate unique candidate, test previous/new signatures, CI and real-device checks. No speculative self-modifying Hook.
