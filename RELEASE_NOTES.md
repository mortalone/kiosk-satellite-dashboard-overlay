## Dashboard Overlay v0.1.0

Initial release:
- Floating Android `WebView` overlay for Kiosk Satellite screensavers.
- Automatic local proxy support (`http://127.0.0.1:2325`) for relative Home Assistant dashboard paths (default `/kalenderlys-display/overlay`).
- Automatic HA chrome removal and Shadow-DOM transparent background styling.
- Configurable position, size (%), margins, opacity, corner radius, zoom, touch passthrough, and conditional HA visibility entity.
- Two-way Home Assistant controls (active switch, transparency switch, position, size preset, opacity) and diagnostic telemetry sensor.
- Complete WebView teardown when hidden (0% idle CPU/RAM).
