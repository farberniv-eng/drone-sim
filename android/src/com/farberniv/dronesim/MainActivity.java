package com.farberniv.dronesim;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;

/** The simulator in a full screen page, plus the one thing a page cannot do: read the remote through its upper socket. It only listens. */
public final class MainActivity extends Activity {
    private static final String TAG = "DroneSim";
    private static final String ASK = "com.farberniv.dronesim.USB";
    private static final String HOME = "https://sim.local/";
    private static final int NONE = 0, ASKING = 1, OPEN = 2, BUSY = 3;

    private WebView web;
    private UsbManager usb;
    private final Sticks sticks = new Sticks();
    private volatile int state = NONE;
    private volatile String name = "";
    private ParcelFileDescriptor fd;
    private Thread reader;

    private final BroadcastReceiver ear = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (UsbManager.ACTION_USB_ACCESSORY_DETACHED.equals(i.getAction())) {
                close();
                state = NONE;
            } else if (ASK.equals(i.getAction())) {
                if (state == ASKING) state = NONE;
                UsbAccessory a = remote();
                if (a != null && usb.hasPermission(a)) open(a);
            }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        usb = (UsbManager) getSystemService(Context.USB_SERVICE);
        IntentFilter f = new IntentFilter(ASK);
        f.addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(ear, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(ear, f);
        page();
        connect();
    }

    private void page() {
        web = new WebView(this);
        web.setBackgroundColor(0xff000000);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "RCAPP");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.i(TAG, "page: " + m.message());
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            /** the page comes out of the app itself, nothing is loaded from the net */
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!u.toString().startsWith("http")) return null;
                if ("sim.local".equals(u.getHost()) && "/".equals(u.getPath())) {
                    try {
                        return new WebResourceResponse("text/html", "utf-8", getAssets().open("sim.html"));
                    } catch (IOException e) {
                        Log.e(TAG, "page is missing", e);
                    }
                }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.getUrl().toString().startsWith(HOME);
            }

            /** a phone that ran out of memory: start the page again instead of closing */
            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                v.destroy();
                page();
                return true;
            }
        });
        setContentView(web);
        full();
        web.loadUrl(HOME);
    }

    private void full() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean on) {
        super.onWindowFocusChanged(on);
        if (on) full();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        connect();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        full();
        if (state != ASKING) connect();
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(ear);
        close();
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("!!(self.appBack&&appBack())", r -> {
            if (!"true".equals(r)) finish();
        });
    }

    private UsbAccessory remote() {
        UsbAccessory[] l = usb.getAccessoryList();
        if (l != null) for (UsbAccessory a : l) if ("DJI".equalsIgnoreCase(a.getManufacturer())) return a;
        return null;
    }

    private void connect() {
        if (state == OPEN) return;
        UsbAccessory a = remote();
        if (a == null) {
            state = NONE;
            return;
        }
        name = String.valueOf(a.getModel()).replace(';', ' ');
        if (usb.hasPermission(a)) {
            open(a);
            return;
        }
        state = ASKING;
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usb.requestPermission(a, PendingIntent.getBroadcast(this, 0, new Intent(ASK).setPackage(getPackageName()), flags));
    }

    private synchronized void open(UsbAccessory a) {
        close();
        try {
            fd = usb.openAccessory(a);
        } catch (RuntimeException e) {
            Log.w(TAG, "open", e);
            fd = null;
        }
        if (fd == null) {
            state = BUSY;
            return;
        }
        sticks.clear();
        state = OPEN;
        final ParcelFileDescriptor mine = fd;
        reader = new Thread(() -> listen(mine), "remote");
        reader.setPriority(Thread.MAX_PRIORITY);
        reader.start();
    }

    private void listen(ParcelFileDescriptor mine) {
        byte[] b = new byte[16384];
        try (FileInputStream in = new FileInputStream(mine.getFileDescriptor())) {
            for (int n; fd == mine && (n = in.read(b)) >= 0; ) sticks.feed(b, n);
        } catch (IOException e) {
            Log.i(TAG, "remote is gone: " + e.getMessage());
        }
        if (fd == mine) state = NONE;
    }

    private synchronized void close() {
        ParcelFileDescriptor f = fd;
        fd = null;
        if (f != null) try {
            f.close();
        } catch (IOException e) {
            Log.i(TAG, "close: " + e.getMessage());
        }
    }

    private final class Bridge {
        @JavascriptInterface
        public String read() {
            return sticks.line(state, name);
        }

        @JavascriptInterface
        public void connect() {
            runOnUiThread(() -> {
                close();
                state = NONE;
                MainActivity.this.connect();
            });
        }
    }
}
