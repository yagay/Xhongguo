# Consolidation V — shared execution, not final acceptance
Base 756c66ed42a81706c374256b07c400a72b0bb647. Keep all existing keys and native playback ownership adapters.
- Shared scan-local hierarchy child index for independent controls, right packing, episode text, Mine and timeline traversal. Preserve separate pruning/visibility rules; no cached hierarchy across layout events.
- Independent visibility claims coexist with registered legacy claims. Do not steal non-registry native ownership.
- Single original-coordinate text editing registry; host rebind wins. Episode label and player text cleanup retain independent claims, deletion wins overlap. Unit tests for coordinate ordering and conflict.
- Remaining work includes settings delta, lifecycle, reflective inventory, media and presentation transaction consolidation. CI is not real-device acceptance.
