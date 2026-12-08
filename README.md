# Dictionary for Light Phone III

A fast, offline-first English dictionary, Scrabble word validator, and etymology reference crafted for the Light Phone III (`com.setholson.dictionary`, v1.0.11) using the official Light SDK.

## What It Can Do
- **Fast Search & Alphabetical Browse** — Look up definitions instantly or browse words A–Z with clean LightOS hairline rows.
- **Scrabble Legality & Tile Score** — Instantly see whether a word is tournament-valid (`SCRABBLE LEGAL`) alongside its exact Scrabble point value (e.g., `24 PTS`).
- **Complete Word Entries** — View part-of-speech tags (`NOUN`, `VERB`, `ADJECTIVE`, etc.), pronunciations, numbered definitions, usage examples, synonyms, and antonyms.
- **Collapsible Word Origins & Etymology** — Expand `ORIGIN / WORD ROOT` on any word to learn where it comes from.
- **Saved Words & Recent Lookups** — Bookmark favorite words for quick study and jump back into recent lookups from the home screen.
- **Offline Core, Zero Clutter** — Built on a local database with pure-black OLED typography, no ads, and no tracking.

## Building & Testing
```bash
./gradlew -DlightSdk.toolOnly=true :tool:lightSdkValidateDependencies :tool:testDebugUnitTest :tool:lintRelease :tool:assembleRelease
```

## Support
If this tool is helpful to you, you can support ongoing development on [Ko-fi](https://ko-fi.com/seth205189).
