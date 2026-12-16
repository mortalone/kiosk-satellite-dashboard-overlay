## Dashboard Overlay v0.1.3

- Fix invisible card bug: use `background-color: transparent` instead of `background: transparent` shorthand so custom cards using `background-image` (such as `calendar-candle-card`) are never erased!
- Add live card DOM diagnostic (card tag & rendered dimensions) to `dashboard_overlay_telemetri`.
