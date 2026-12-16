# Kiosk Satellite — Dashboard Overlay

Floating Home Assistant dashboard overlay plugin for **Kiosk Satellite** (Android).

Displays any Home Assistant Lovelace dashboard view (such as the Danish Christmas Calendar Candle `/kalenderlys-display/overlay`, weather radar, countdowns, or status cards) directly on top of **any** Kiosk Satellite screensaver (*Familie Album*, *Nature Frame*, *Music Screensaver*, etc.).

## Features
- **Works over all screensavers:** Renders in Kiosk Satellite's Android overlay layer independent of the active screensaver.
- **True transparent background:** Automatically strips HA topbar/sidebar chrome and makes dashboard/card backgrounds transparent so elements float cleanly over photos.
- **Full layout control:** 9 anchor positions, width/height in %, X/Y margins, opacity, corner radius, and zoom.
- **Touch passthrough:** Taps pass through to wake the dashboard normally (optional).
- **Zero idle overhead:** Destroys the WebView completely when the screensaver is inactive or the overlay is turned off.
- **Two-way Home Assistant controls & telemetry:**
  - `switch.*_dashboard_overlay_aktiv`
  - `switch.*_dashboard_overlay_transparent`
  - `select.*_dashboard_overlay_placering`
  - `select.*_dashboard_overlay_storrelse`
  - `select.*_dashboard_overlay_opacitet`
  - `sensor.*_dashboard_overlay_telemetri`

## Installation
Install the latest `.zip` release from GitHub Releases directly in Kiosk Satellite's Plugin Manager.
