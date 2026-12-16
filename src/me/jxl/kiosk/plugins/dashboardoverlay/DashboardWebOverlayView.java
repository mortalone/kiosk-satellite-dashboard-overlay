// SPDX-License-Identifier: MIT
package me.jxl.kiosk.plugins.dashboardoverlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

public final class DashboardWebOverlayView extends FrameLayout {
    public interface Listener {
        void onPageLoaded(String url);
        void onPageError(String url, String error);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView webView;
    private Listener listener;

    private boolean passThroughTouch = true;
    private boolean transparentBackground = true;
    private float cornerRadiusPx = 0f;
    private String loadedUrl = "";
    private boolean destroyed = false;

    private final Runnable injectCssTask = this::injectCleanStyles;

    public DashboardWebOverlayView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setBackgroundColor(Color.TRANSPARENT);
        setClipChildren(true);
        setClipToPadding(true);
        initWebView(context);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void initWebView(Context context) {
        webView = new WebView(context);
        webView.setBackgroundColor(Color.TRANSPARENT);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= 21) {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (destroyed) return;
                scheduleStyleInjection();
                if (listener != null) {
                    listener.onPageLoaded(url != null ? url : loadedUrl);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (destroyed) return;
                if (Build.VERSION.SDK_INT >= 23 && request != null && request.isForMainFrame()) {
                    String desc = error != null && error.getDescription() != null
                            ? error.getDescription().toString()
                            : "WebView error";
                    if (listener != null) {
                        listener.onPageError(request.getUrl().toString(), desc);
                    }
                }
            }
        });

        addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public void configureVisuals(int opacityPercent, int cornerRadiusDp, boolean transparentBg,
                                 boolean passThrough, int zoomPercent) {
        this.passThroughTouch = passThrough;
        this.transparentBackground = transparentBg;

        float alpha = Math.max(0.15f, Math.min(1.0f, opacityPercent / 100.0f));
        setAlpha(alpha);

        float density = getResources().getDisplayMetrics().density;
        this.cornerRadiusPx = Math.max(0f, cornerRadiusDp * density);
        if (Build.VERSION.SDK_INT >= 21) {
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    if (cornerRadiusPx > 0.5f) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadiusPx);
                    } else {
                        outline.setRect(0, 0, view.getWidth(), view.getHeight());
                    }
                }
            });
            setClipToOutline(cornerRadiusPx > 0.5f);
        }

        if (webView != null && !destroyed) {
            webView.setBackgroundColor(transparentBg ? Color.TRANSPARENT : 0xFF111111);
            int clampedZoom = Math.max(50, Math.min(200, zoomPercent));
            try {
                webView.setInitialScale(clampedZoom);
            } catch (Throwable ignored) {}
            scheduleStyleInjection();
        }
        invalidate();
    }

    public void loadUrlIfChanged(String url, boolean forceReload) {
        if (destroyed || webView == null || url == null || url.isEmpty()) return;
        if (forceReload || !url.equals(loadedUrl)) {
            loadedUrl = url;
            webView.loadUrl(url);
        }
    }

    public void reload() {
        if (destroyed || webView == null) return;
        if (loadedUrl != null && !loadedUrl.isEmpty()) {
            try { webView.clearCache(true); } catch (Throwable ignored) {}
            webView.reload();
        }
    }

    public void destroyCleanly() {
        if (destroyed) return;
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        listener = null;
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.onPause();
                webView.loadUrl("about:blank");
                removeView(webView);
                webView.removeAllViews();
                webView.destroy();
            } catch (Throwable ignored) {}
            webView = null;
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return !passThroughTouch && super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (passThroughTouch) {
            return false;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (passThroughTouch) {
            return false;
        }
        return super.onTouchEvent(event);
    }

    private void scheduleStyleInjection() {
        main.removeCallbacks(injectCssTask);
        main.postDelayed(injectCssTask, 350);
        main.postDelayed(injectCssTask, 1200);
        main.postDelayed(injectCssTask, 3000);
        main.postDelayed(injectCssTask, 6000);
    }

    private void injectCleanStyles() {
        if (destroyed || webView == null) return;
        final boolean transparent = this.transparentBackground;
        final String js = "(function(){"
                + "var T=" + (transparent ? "true" : "false") + ";"
                + "var css='html,body{margin:0!important;padding:0!important;overflow:hidden!important;width:100%!important;height:100%!important;'"
                + "+(T?'background-color:transparent!important;--primary-background-color:transparent!important;--secondary-background-color:transparent!important;--card-background-color:transparent!important;--ha-card-background:transparent!important;--ha-card-border-width:0px!important;--ha-card-box-shadow:none!important;':'')"
                + "+'}';"
                + "function injectRoot(root,extra){"
                + "  if(!root)return;"
                + "  var id='ks-dash-overlay-css';"
                + "  var s=root.getElementById?root.getElementById(id):root.querySelector('#'+id);"
                + "  if(!s){s=document.createElement('style');s.id=id;root.appendChild(s);}"
                + "  s.textContent=css+(extra||'');"
                + "}"
                + "injectRoot(document.head,'');"
                + "var seen=new Set();var diag=[location.pathname];"
                + "function walk(node){"
                + "  if(!node||seen.has(node))return;"
                + "  seen.add(node);"
                + "  var tag=(node.tagName||'').toLowerCase();"
                + "  if(tag==='calendar-candle-card'){"
                + "    var r=node.getBoundingClientRect();"
                + "    diag.push('candle('+Math.round(r.width)+'x'+Math.round(r.height)+')');"
                + "  }else if(tag==='hui-error-card'){"
                + "    var r=node.getBoundingClientRect();"
                + "    if(r.width>0||r.height>0||diag.length<3){"
                + "      var txt=(node.shadowRoot?node.shadowRoot.textContent:node.textContent)||'';"
                + "      txt=txt.replace(/\\s+/g,' ').trim().substring(0,80);"
                + "      diag.push('err('+Math.round(r.width)+'x'+Math.round(r.height)+'):'+txt);"
                + "    }"
                + "  }"
                + "  if(node.shadowRoot){"
                + "    var extra='';"
                + "    if(tag==='hui-root'){"
                + "      extra='.header,app-header,.toolbar,.edit-mode{display:none!important;}#view{min-height:100vh!important;height:100vh!important;padding:0!important;margin:0!important;'+(T?'background-color:transparent!important;':'')+'}';"
                + "    }else if(tag==='ha-drawer'){"
                + "      extra='aside,.mdc-drawer{display:none!important;}.mdc-drawer-app-content{margin:0!important;padding:0!important;}';"
                + "    }else if(tag==='home-assistant-main'||tag==='ha-panel-lovelace'||tag==='hui-panel-view'){"
                + "      extra=':host{--header-height:0px!important;'+(T?'background-color:transparent!important;':'')+'}';"
                + "    }else if(T&&tag==='ha-card'){"
                + "      extra=':host,ha-card{background-color:transparent!important;border:none!important;box-shadow:none!important;}';"
                + "    }"
                + "    injectRoot(node.shadowRoot,extra);"
                + "    var children=node.shadowRoot.querySelectorAll('*');"
                + "    for(var i=0;i<children.length;i++)walk(children[i]);"
                + "  }"
                + "  if(node.children){"
                + "    for(var j=0;j<node.children.length;j++)walk(node.children[j]);"
                + "  }"
                + "}"
                + "walk(document.body);"
                + "return diag.join(',');"
                + "})();";
        try {
            webView.evaluateJavascript(js, value -> {
                if (destroyed || listener == null || value == null) return;
                String clean = value.replace("\"", "").trim();
                if (!clean.isEmpty() && !"null".equals(clean)) {
                    listener.onPageLoaded(loadedUrl + "|" + clean);
                }
            });
        } catch (Throwable ignored) {}
    }
}
