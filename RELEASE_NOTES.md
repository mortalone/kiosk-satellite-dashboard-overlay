## Dashboard Overlay v0.1.5

- Fix blank/grey WebView rendering on AOSP Android 14 (Raspberry Pi 4) by removing explicit `LAYER_TYPE_HARDWARE` override on the transparent WebView (uses Android's native Chromium compositor).
- Restore fast `LOAD_DEFAULT` caching while still clearing cache on explicit `reloadOverlay` calls.
- Deduplicate DOM diagnostic telemetry output.
