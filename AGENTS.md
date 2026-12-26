# CodeGram — Agent Engineering Guidelines

## Fast Testing Rule — Debug APK Only

1. During active testing, EVERY push to `main` builds **ONLY `CodeGram-debug.apk`** (never Release APK).
2. Release APK builds are strictly reserved for explicit `v*` tags or when the user says "build release APK".
3. Always keep `codegram-release.jks` signing on Debug APK for frictionless in-place updates (`SHA-256: 37:23:00:84:CA:3B:82:9D:9C:68:1B:0C:E6:89:BE:A6:2A:2F:19:E7:B7:D0:33:ED:43:10:DE:77:9E:F4:38:8C`).
4. After CI turns GREEN, download ONLY `CodeGram-debug.apk` into `$HOME/codegram_dl_tmp` first, verify non-empty size, then copy to `/storage/emulated/0/CodeGram/CodeGram-debug.apk` (never `rm -f` existing APK before download succeeds).
5. Never touch or regress any item in `LOCKED_WORKING_FEATURES.md`.
