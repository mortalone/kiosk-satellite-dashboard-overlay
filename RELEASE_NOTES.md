## Dashboard Overlay v0.1.4

- Force fresh WebView resource loading (`LOAD_NO_CACHE` + `clearCache(true)`) so newly installed HACS/Marketplace cards (like `calendar-candle-card`) load immediately without stale cache errors.
- Report `location.pathname` and exact `hui-error-card` text in `dashboard_overlay_telemetri` for instant diagnosis.
