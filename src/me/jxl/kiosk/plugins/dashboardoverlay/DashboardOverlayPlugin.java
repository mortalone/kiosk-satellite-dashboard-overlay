// SPDX-License-Identifier: MIT
package me.jxl.kiosk.plugins.dashboardoverlay;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.PluginHost;

public final class DashboardOverlayPlugin implements KioskPlugin {
    private static final String DEFAULT_PROXY_BASE = "http://127.0.0.1:2325";
    private static final String[] POSITION_OPTIONS = new String[]{
            "Top left", "Top center", "Top right",
            "Center left", "Center", "Center right",
            "Bottom left", "Bottom center", "Bottom right"
    };
    private static final String[] SIZE_PRESET_OPTIONS = new String[]{
            "Lille (22%x28%)",
            "Medium (32%x38%)",
            "Stor (42%x50%)",
            "Bred (60%x35%)",
            "Fuld (100%x100%)",
            "Brugerdefineret"
    };
    private static final String[] OPACITY_OPTIONS = new String[]{
            "100%", "95%", "90%", "85%", "75%", "60%", "40%"
    };

    private static volatile View lastMountedOverlay;

    private PluginHost host;
    private Context context;
    private WindowManager windowManager;
    private final Handler main = new Handler(Looper.getMainLooper());

    private BroadcastReceiver dreamReceiver;
    private Application.ActivityLifecycleCallbacks lifecycleCallbacks;
    private Activity currentActivity;

    // Settings
    private boolean enabled = true;
    private String dashboardUrl = "/kalenderlys-display/overlay";
    private String overlayTarget = "Screensaver only";
    private String visibilityEntity = "";
    private String visibilityCondition = "Equals";
    private String visibilityValue = "on";
    private String position = "Bottom right";
    private int widthPercent = 32;
    private int heightPercent = 38;
    private int offsetX = 16;
    private int offsetY = 16;
    private int opacity = 95;
    private int cornerRadius = 16;
    private boolean transparentBackground = true;
    private boolean passThroughTouch = true;
    private int zoomPercent = 100;
    private int refreshIntervalMinutes = 0;

    // Runtime state
    private boolean kioskScreensaverActive = false;
    private boolean dreaming = false;
    private String subscribedVisibilityEntity = "";
    private String visibilityEntityState = "";
    private DashboardWebOverlayView overlayView;
    private int mountedWidthPx = -1;
    private int mountedHeightPx = -1;
    private int mountedGravity = -1;
    private int mountedOffsetX = -1;
    private int mountedOffsetY = -1;
    private boolean mountedPassThrough = true;

    private String lastTelemetry = "";
    private String lastError = "";
    private String lastLoadedAt = "";

    private final Runnable periodicReloadTask = new Runnable() {
        @Override
        public void run() {
            if (overlayView != null && refreshIntervalMinutes > 0) {
                overlayView.reload();
                publishTelemetry("RELOADED");
                main.postDelayed(this, refreshIntervalMinutes * 60_000L);
            }
        }
    };

    @Override
    public void start(PluginHost host, Map<String, Object> settings) throws Exception {
        this.host = host;
        this.context = applicationContext(host);
        if (this.context != null) {
            this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            registerDreamReceiver();
            registerActivityLifecycle();
        }

        applySettings(settings);
        publishControls();

        if (this.host != null) {
            this.host.subscribe("screensaver.state");
            this.host.subscribe("screensaver.view");
            syncVisibilitySubscription();

            try {
                this.host.executeCommand("isScreensaverActive", Collections.emptyMap(), (ok, data, err) -> {
                    if (ok && data instanceof Boolean) {
                        kioskScreensaverActive = (Boolean) data;
                        main.post(this::updateOverlayState);
                    }
                });
            } catch (Throwable ignored) {}

            try {
                this.host.status("Dashboard Overlay ready.", false);
            } catch (Throwable ignored) {}
        }

        main.post(this::updateOverlayState);
    }

    @Override
    public void configure(Map<String, Object> settings) throws Exception {
        applySettings(settings);
        syncVisibilitySubscription();
        publishControls();
        main.post(this::updateOverlayState);
    }

    @Override
    public void execute(String command, Map<String, Object> arguments) throws Exception {
        if ("reloadOverlay".equals(command)) {
            main.post(() -> {
                if (overlayView != null) {
                    overlayView.reload();
                    publishTelemetry("MANUAL_RELOAD");
                }
            });
        } else if ("showOverlay".equals(command)) {
            enabled = true;
            persistSingleSetting("enabled", true);
            publishControls();
            main.post(this::updateOverlayState);
        } else if ("hideOverlay".equals(command)) {
            enabled = false;
            persistSingleSetting("enabled", false);
            publishControls();
            main.post(this::updateOverlayState);
        }
    }

    @Override
    public void onEvent(String event, Map<String, Object> payload) throws Exception {
        if (event == null) return;
        Map<String, Object> safePayload = payload != null ? payload : Collections.emptyMap();

        if ("ks.screensaver.state".equals(event) || "screensaver.state".equals(event)) {
            if (safePayload.containsKey("active")) {
                kioskScreensaverActive = Boolean.TRUE.equals(safePayload.get("active"));
                main.post(this::updateOverlayState);
            }
            return;
        }

        if ("switch.dashboard_overlay_aktiv".equals(event)) {
            enabled = Boolean.TRUE.equals(safePayload.get("on"));
            persistSingleSetting("enabled", enabled);
            publishControls();
            main.post(this::updateOverlayState);
            return;
        }

        if ("switch.dashboard_overlay_transparent".equals(event)) {
            transparentBackground = Boolean.TRUE.equals(safePayload.get("on"));
            persistSingleSetting("transparentBackground", transparentBackground);
            publishControls();
            main.post(this::updateOverlayState);
            return;
        }

        if ("select.dashboard_overlay_placering".equals(event)) {
            Object opt = safePayload.get("option");
            if (opt != null) {
                position = String.valueOf(opt);
                persistSingleSetting("position", position);
                publishControls();
                main.post(this::updateOverlayState);
            }
            return;
        }

        if ("select.dashboard_overlay_storrelse".equals(event)) {
            Object opt = safePayload.get("option");
            if (opt != null) {
                applySizePreset(String.valueOf(opt));
                publishControls();
                main.post(this::updateOverlayState);
            }
            return;
        }

        if ("select.dashboard_overlay_opacitet".equals(event)) {
            Object opt = safePayload.get("option");
            if (opt != null) {
                String s = String.valueOf(opt).replace("%", "").trim();
                try {
                    opacity = clamp(Integer.parseInt(s), 15, 100);
                    persistSingleSetting("opacity", opacity);
                    publishControls();
                    main.post(this::updateOverlayState);
                } catch (Throwable ignored) {}
            }
            return;
        }

        if (event.startsWith("ks.ha.entity.")) {
            Object idObj = safePayload.get("entityId");
            String id = idObj != null ? String.valueOf(idObj) : event.substring("ks.ha.entity.".length());
            if (!subscribedVisibilityEntity.isEmpty() && subscribedVisibilityEntity.equals(id)) {
                visibilityEntityState = safePayload.get("state") == null ? "" : String.valueOf(safePayload.get("state"));
                main.post(this::updateOverlayState);
            }
        }
    }

    @Override
    public void stop() throws Exception {
        main.removeCallbacksAndMessages(null);
        if (host != null) {
            try { host.unsubscribe("screensaver.state"); } catch (Throwable ignored) {}
            try { host.unsubscribe("screensaver.view"); } catch (Throwable ignored) {}
            if (!subscribedVisibilityEntity.isEmpty()) {
                try { host.unsubscribe("ha.entity." + subscribedVisibilityEntity); } catch (Throwable ignored) {}
                subscribedVisibilityEntity = "";
            }
            removeControls();
        }
        if (dreamReceiver != null && context != null) {
            try { context.unregisterReceiver(dreamReceiver); } catch (Throwable ignored) {}
            dreamReceiver = null;
        }
        if (lifecycleCallbacks != null && context instanceof Application) {
            try { ((Application) context).unregisterActivityLifecycleCallbacks(lifecycleCallbacks); } catch (Throwable ignored) {}
            lifecycleCallbacks = null;
        }
        main.post(this::teardownOverlay);
        host = null;
        context = null;
        windowManager = null;
    }

    // --- Settings & HA Controls ---

    private void applySettings(Map<String, Object> values) {
        if (values == null) return;
        enabled = boolSetting(values, "enabled", true);
        dashboardUrl = stringSetting(values, "dashboardUrl", "/kalenderlys-display/overlay");
        overlayTarget = stringSetting(values, "overlayTarget", "Screensaver only");
        visibilityEntity = stringSetting(values, "visibilityEntity", "");
        visibilityCondition = stringSetting(values, "visibilityCondition", "Equals");
        visibilityValue = stringSetting(values, "visibilityValue", "on");
        position = stringSetting(values, "position", "Bottom right");
        widthPercent = clamp(intSetting(values, "widthPercent", 32), 10, 100);
        heightPercent = clamp(intSetting(values, "heightPercent", 38), 10, 100);
        offsetX = clamp(intSetting(values, "offsetX", 16), 0, 300);
        offsetY = clamp(intSetting(values, "offsetY", 16), 0, 300);
        opacity = clamp(intSetting(values, "opacity", 95), 15, 100);
        cornerRadius = clamp(intSetting(values, "cornerRadius", 16), 0, 48);
        transparentBackground = boolSetting(values, "transparentBackground", true);
        passThroughTouch = boolSetting(values, "passThroughTouch", true);
        zoomPercent = clamp(intSetting(values, "zoomPercent", 100), 50, 200);
        refreshIntervalMinutes = clamp(intSetting(values, "refreshIntervalMinutes", 0), 0, 1440);
    }

    private void applySizePreset(String preset) {
        if (preset == null) return;
        if (preset.startsWith("Lille")) {
            widthPercent = 22; heightPercent = 28;
        } else if (preset.startsWith("Medium")) {
            widthPercent = 32; heightPercent = 38;
        } else if (preset.startsWith("Stor")) {
            widthPercent = 42; heightPercent = 50;
        } else if (preset.startsWith("Bred")) {
            widthPercent = 60; heightPercent = 35;
        } else if (preset.startsWith("Fuld")) {
            widthPercent = 100; heightPercent = 100;
        } else {
            return;
        }
        Map<String, Object> patch = new HashMap<>();
        patch.put("widthPercent", widthPercent);
        patch.put("heightPercent", heightPercent);
        if (host != null) {
            try { host.saveSettings(patch); } catch (Throwable ignored) {}
        }
    }

    private String currentSizePresetLabel() {
        if (widthPercent == 22 && heightPercent == 28) return "Lille (22%x28%)";
        if (widthPercent == 32 && heightPercent == 38) return "Medium (32%x38%)";
        if (widthPercent == 42 && heightPercent == 50) return "Stor (42%x50%)";
        if (widthPercent == 60 && heightPercent == 35) return "Bred (60%x35%)";
        if (widthPercent == 100 && heightPercent == 100) return "Fuld (100%x100%)";
        return "Brugerdefineret";
    }

    private String nearestOpacityOption() {
        String best = "95%";
        int bestDiff = 999;
        for (String opt : OPACITY_OPTIONS) {
            int val = Integer.parseInt(opt.replace("%", ""));
            int diff = Math.abs(val - opacity);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = opt;
            }
        }
        return best;
    }

    private void publishControls() {
        if (host == null) return;
        try { host.publishSwitch("dashboard_overlay_aktiv", "Dashboard Overlay: Aktiv", enabled); } catch (Throwable ignored) {}
        try { host.publishSwitch("dashboard_overlay_transparent", "Dashboard Overlay: Transparent baggrund", transparentBackground); } catch (Throwable ignored) {}
        try { host.publishSelect("dashboard_overlay_placering", "Dashboard Overlay: Placering", POSITION_OPTIONS, position); } catch (Throwable ignored) {}
        try { host.publishSelect("dashboard_overlay_storrelse", "Dashboard Overlay: Størrelse", SIZE_PRESET_OPTIONS, currentSizePresetLabel()); } catch (Throwable ignored) {}
        try { host.publishSelect("dashboard_overlay_opacitet", "Dashboard Overlay: Opacitet", OPACITY_OPTIONS, nearestOpacityOption()); } catch (Throwable ignored) {}
    }

    private void removeControls() {
        if (host == null) return;
        try { host.removeSwitch("dashboard_overlay_aktiv"); } catch (Throwable ignored) {}
        try { host.removeSwitch("dashboard_overlay_transparent"); } catch (Throwable ignored) {}
        try { host.removeSelect("dashboard_overlay_placering"); } catch (Throwable ignored) {}
        try { host.removeSelect("dashboard_overlay_storrelse"); } catch (Throwable ignored) {}
        try { host.removeSelect("dashboard_overlay_opacitet"); } catch (Throwable ignored) {}
        try { host.removeTextSensor("dashboard_overlay_telemetri"); } catch (Throwable ignored) {}
    }

    private void persistSingleSetting(String key, Object value) {
        if (host == null) return;
        Map<String, Object> patch = new HashMap<>();
        patch.put(key, value);
        try { host.saveSettings(patch); } catch (Throwable ignored) {}
    }

    private void syncVisibilitySubscription() {
        if (host == null) return;
        String target = visibilityEntity == null ? "" : visibilityEntity.trim();
        if (target.equals(subscribedVisibilityEntity)) return;
        if (!subscribedVisibilityEntity.isEmpty()) {
            try { host.unsubscribe("ha.entity." + subscribedVisibilityEntity); } catch (Throwable ignored) {}
            subscribedVisibilityEntity = "";
            visibilityEntityState = "";
        }
        if (!target.isEmpty()) {
            subscribedVisibilityEntity = target;
            try { host.subscribe("ha.entity." + target); } catch (Throwable ignored) {}
        }
    }

    // --- Visibility & Rendering ---

    private String evaluateHideReason() {
        if (!enabled) return "disabled_by_switch";
        String resolvedUrl = resolveUrl(dashboardUrl);
        if (resolvedUrl.isEmpty()) return "empty_url";

        boolean targetOk;
        if ("Always (Screensaver + Dashboards)".equals(overlayTarget)) {
            targetOk = true;
        } else if ("Screensaver + Fotoo".equals(overlayTarget)) {
            targetOk = kioskScreensaverActive || dreaming;
        } else {
            targetOk = kioskScreensaverActive;
        }
        if (!targetOk) return "screensaver_inactive";

        if (!subscribedVisibilityEntity.isEmpty()) {
            String actual = visibilityEntityState == null ? "" : visibilityEntityState.trim();
            String expected = visibilityValue == null ? "" : visibilityValue.trim();
            boolean match;
            if ("Not equals".equals(visibilityCondition)) {
                match = !actual.equalsIgnoreCase(expected);
            } else if ("Not empty".equals(visibilityCondition)) {
                match = !actual.isEmpty() && !"unknown".equalsIgnoreCase(actual) && !"unavailable".equalsIgnoreCase(actual);
            } else {
                match = actual.equalsIgnoreCase(expected);
            }
            if (!match) return "visibility_entity=" + (actual.isEmpty() ? "unknown" : actual);
        }

        return null; // Allowed to show!
    }

    private String resolveUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (s.startsWith("http://") || s.startsWith("https://")) return s;
        if (!s.startsWith("/")) s = "/" + s;
        return DEFAULT_PROXY_BASE + s;
    }

    private void updateOverlayState() {
        String hideReason = evaluateHideReason();
        if (hideReason != null) {
            teardownOverlay();
            publishTelemetry("HIDDEN|" + hideReason);
            return;
        }
        ensureOverlayMounted();
    }

    private void ensureOverlayMounted() {
        if (context == null) return;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int widthPx = Math.max(dp(80), Math.round(dm.widthPixels * (widthPercent / 100.0f)));
        int heightPx = Math.max(dp(80), Math.round(dm.heightPixels * (heightPercent / 100.0f)));
        int gravity = parseGravity(position);
        int offX = dp(offsetX);
        int offY = dp(offsetY);
        String targetUrl = resolveUrl(dashboardUrl);

        boolean geometryChanged = (overlayView == null)
                || mountedWidthPx != widthPx
                || mountedHeightPx != heightPx
                || mountedGravity != gravity
                || mountedOffsetX != offX
                || mountedOffsetY != offY
                || mountedPassThrough != passThroughTouch;

        if (overlayView == null) {
            removeStaleOverlay();
            overlayView = new DashboardWebOverlayView(context, new DashboardWebOverlayView.Listener() {
                @Override
                public void onPageLoaded(String url) {
                    lastError = "";
                    lastLoadedAt = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
                    String extra = "";
                    if (url != null && url.contains("|")) {
                        extra = "|" + url.substring(url.indexOf('|') + 1);
                    }
                    publishTelemetry("SHOWN|" + dashboardUrl + "|" + widthPercent + "x" + heightPercent + "%|loaded=" + lastLoadedAt + extra);
                }

                @Override
                public void onPageError(String url, String error) {
                    lastError = error;
                    publishTelemetry("ERROR|" + error + "|" + dashboardUrl);
                }
            });
        } else if (geometryChanged) {
            removeOverlayView(overlayView);
        }

        overlayView.configureVisuals(opacity, cornerRadius, transparentBackground, passThroughTouch, zoomPercent);

        if (geometryChanged) {
            if (addOverlayView(overlayView, widthPx, heightPx, gravity, offX, offY, passThroughTouch)) {
                lastMountedOverlay = overlayView;
                mountedWidthPx = widthPx;
                mountedHeightPx = heightPx;
                mountedGravity = gravity;
                mountedOffsetX = offX;
                mountedOffsetY = offY;
                mountedPassThrough = passThroughTouch;
            }
        }

        overlayView.loadUrlIfChanged(targetUrl, false);

        main.removeCallbacks(periodicReloadTask);
        if (refreshIntervalMinutes > 0) {
            main.postDelayed(periodicReloadTask, refreshIntervalMinutes * 60_000L);
        }

        publishTelemetry("SHOWN|" + dashboardUrl + "|" + widthPercent + "x" + heightPercent + "%|pos=" + position + "|tr=" + transparentBackground);
    }

    private void teardownOverlay() {
        main.removeCallbacks(periodicReloadTask);
        if (overlayView != null) {
            removeOverlayView(overlayView);
            overlayView.destroyCleanly();
            if (lastMountedOverlay == overlayView) lastMountedOverlay = null;
            overlayView = null;
        }
        mountedWidthPx = -1;
        mountedHeightPx = -1;
        mountedGravity = -1;
    }

    private void removeStaleOverlay() {
        View stale = lastMountedOverlay;
        lastMountedOverlay = null;
        if (stale != null && stale != overlayView) {
            removeOverlayView(stale);
            if (stale instanceof DashboardWebOverlayView) {
                ((DashboardWebOverlayView) stale).destroyCleanly();
            }
        }
        try {
            Activity activity = activeKioskActivity();
            if (activity == null) return;
            View content = activity.findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) return;
            ViewGroup root = (ViewGroup) content;
            for (int i = root.getChildCount() - 1; i >= 0; i--) {
                View child = root.getChildAt(i);
                if (child != overlayView && child.getClass().getName().equals(DashboardWebOverlayView.class.getName())) {
                    root.removeViewAt(i);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void publishTelemetry(String state) {
        if (host == null || state == null) return;
        String trimmed = state.length() > 240 ? state.substring(0, 240) : state;
        if (trimmed.equals(lastTelemetry)) return;
        lastTelemetry = trimmed;
        try {
            host.publishTextSensor("dashboard_overlay_telemetri", "Dashboard Overlay: Telemetri", trimmed);
        } catch (Throwable ignored) {}
    }

    // --- Window & Activity Mounting ---

    private boolean addOverlayView(View view, int width, int height, int gravity, int xOffset, int yOffset, boolean passThrough) {
        if (view == null) return false;
        if (!dreaming) {
            Activity activity = activeKioskActivity();
            if (activity != null) {
                View content = activity.findViewById(android.R.id.content);
                if (content instanceof FrameLayout) {
                    FrameLayout root = (FrameLayout) content;
                    FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, gravity);
                    if ((gravity & Gravity.TOP) == Gravity.TOP) params.topMargin = yOffset;
                    else if ((gravity & Gravity.BOTTOM) == Gravity.BOTTOM) params.bottomMargin = yOffset;
                    if ((gravity & Gravity.START) == Gravity.START) params.leftMargin = xOffset;
                    else if ((gravity & Gravity.END) == Gravity.END) params.rightMargin = xOffset;
                    root.addView(view, params);
                    if (Build.VERSION.SDK_INT >= 21) view.setZ(95000f);
                    view.bringToFront();
                    root.invalidate();
                    return true;
                }
            }
        }

        if (windowManager == null) return false;
        try {
            int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            if (passThrough) {
                flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            }
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    width,
                    height,
                    Build.VERSION.SDK_INT >= 26
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    flags,
                    PixelFormat.TRANSLUCENT);
            params.gravity = gravity;
            params.x = xOffset;
            params.y = yOffset;
            windowManager.addView(view, params);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void removeOverlayView(View view) {
        if (view == null) return;
        try {
            ViewParent parent = view.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(view);
                return;
            }
        } catch (Throwable ignored) {}
        if (windowManager != null) {
            try { windowManager.removeViewImmediate(view); } catch (Throwable ignored) {}
        }
    }

    private static int parseGravity(String pos) {
        if (pos == null) return Gravity.BOTTOM | Gravity.END;
        int g = 0;
        if (pos.startsWith("Top")) g |= Gravity.TOP;
        else if (pos.startsWith("Bottom")) g |= Gravity.BOTTOM;
        else g |= Gravity.CENTER_VERTICAL;

        if (pos.endsWith("left")) g |= Gravity.START;
        else if (pos.endsWith("right")) g |= Gravity.END;
        else g |= Gravity.CENTER_HORIZONTAL;

        return g;
    }

    private int dp(float value) {
        if (context == null) return Math.round(value * 2.0f);
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String stringSetting(Map<String, Object> m, String k, String def) {
        Object v = m.get(k);
        return v != null ? String.valueOf(v).trim() : def;
    }

    private static int intSetting(Map<String, Object> m, String k, int def) {
        Object v = m.get(k);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v != null) {
            try { return Integer.parseInt(String.valueOf(v).trim()); } catch (Throwable ignored) {}
        }
        return def;
    }

    private static boolean boolSetting(Map<String, Object> m, String k, boolean def) {
        Object v = m.get(k);
        if (v instanceof Boolean) return (Boolean) v;
        if (v != null) {
            String s = String.valueOf(v).trim().toLowerCase(Locale.US);
            if ("true".equals(s) || "1".equals(s) || "on".equals(s)) return true;
            if ("false".equals(s) || "0".equals(s) || "off".equals(s)) return false;
        }
        return def;
    }

    private void registerDreamReceiver() {
        dreamReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String act = intent.getAction();
                if ("android.intent.action.DREAMING_STARTED".equals(act)) {
                    dreaming = true;
                    updateOverlayState();
                } else if ("android.intent.action.DREAMING_STOPPED".equals(act)) {
                    dreaming = false;
                    updateOverlayState();
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction("android.intent.action.DREAMING_STARTED");
        filter.addAction("android.intent.action.DREAMING_STOPPED");
        try { context.registerReceiver(dreamReceiver, filter); } catch (Throwable ignored) {}
    }

    private void registerActivityLifecycle() {
        if (!(context instanceof Application)) return;
        lifecycleCallbacks = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) {
                currentActivity = activity;
                main.post(DashboardOverlayPlugin.this::updateOverlayState);
            }
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivityStarted(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}
            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}
            @Override public void onActivityDestroyed(Activity activity) {
                if (currentActivity == activity) currentActivity = null;
            }
        };
        ((Application) context).registerActivityLifecycleCallbacks(lifecycleCallbacks);
    }

    private Activity activeKioskActivity() {
        if (currentActivity != null && !currentActivity.isFinishing()
                && (Build.VERSION.SDK_INT < 17 || !currentActivity.isDestroyed())) {
            return currentActivity;
        }
        Activity activity = findResumedActivity();
        if (activity != null) currentActivity = activity;
        return activity;
    }

    private Activity findResumedActivity() {
        try {
            Class<?> threadClass = Class.forName("android.app.ActivityThread");
            Method currentThread = threadClass.getDeclaredMethod("currentActivityThread");
            currentThread.setAccessible(true);
            Object thread = currentThread.invoke(null);
            if (thread == null) return null;

            Field activitiesField = threadClass.getDeclaredField("mActivities");
            activitiesField.setAccessible(true);
            Object activitiesObject = activitiesField.get(thread);
            if (!(activitiesObject instanceof Map)) return null;

            Activity fallback = null;
            for (Object record : ((Map<?, ?>) activitiesObject).values()) {
                if (record == null) continue;
                Class<?> recordClass = record.getClass();
                Field activityField = recordClass.getDeclaredField("activity");
                activityField.setAccessible(true);
                Object activityValue = activityField.get(record);
                if (!(activityValue instanceof Activity)) continue;
                Activity activity = (Activity) activityValue;
                if (!activity.getPackageName().equals(context.getPackageName())
                        || activity.isFinishing()
                        || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) {
                    continue;
                }
                if (activity.hasWindowFocus()) return activity;
                fallback = activity;
            }
            return fallback;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Context applicationContext(PluginHost host) {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentApplication = activityThread.getDeclaredMethod("currentApplication");
            currentApplication.setAccessible(true);
            Object value = currentApplication.invoke(null);
            if (value instanceof Application) return ((Application) value).getApplicationContext();
            if (value instanceof Context) return ((Context) value).getApplicationContext();
        } catch (Throwable ignored) {}
        return null;
    }
}
