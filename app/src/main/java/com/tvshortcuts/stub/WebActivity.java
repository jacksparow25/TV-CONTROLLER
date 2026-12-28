package com.tvshortcuts.stub;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

/** Shows one website full screen, with a pointer driven by the TV remote. */
public class WebActivity extends Activity {
    private FrameLayout root;
    private WebView web;
    private Pointer pointer;
    private View video;
    private WebChromeClient.CustomViewCallback videoDone;
    private float x = -1, y = -1, d;
    private long downTime;
    private boolean pressing;
    private final Runnable hide = new Runnable() {
        public void run() { pointer.setVisibility(View.INVISIBLE); }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        d = getResources().getDisplayMetrics().density;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        final String url = getIntent().getStringExtra("url");
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        try {
            web = new WebView(this);
        } catch (Exception e) {
            Toast.makeText(this, "This TV has no web view", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
        web.setBackgroundColor(Color.BLACK);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String scheme = r.getUrl().getScheme();
                // block app and store links that ads try to open
                return !("http".equals(scheme) || "https".equals(scheme));
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) Toast.makeText(WebActivity.this, "Could not load. Check the TV's internet, then open again.", Toast.LENGTH_LONG).show();
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                finish();
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View v, CustomViewCallback cb) {
                if (video != null) { cb.onCustomViewHidden(); return; }
                video = v;
                videoDone = cb;
                root.addView(v, new FrameLayout.LayoutParams(-1, -1));
                pointer.bringToFront();
            }

            @Override
            public void onHideCustomView() { closeVideo(); }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        pointer = new Pointer(this);
        root.addView(pointer, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        web.requestFocus();
        web.loadUrl(url);
        showPointer();
    }

    private void closeVideo() {
        if (video == null) return;
        root.removeView(video);
        video = null;
        videoDone.onCustomViewHidden();
        web.requestFocus();
    }

    private void showPointer() {
        pointer.setVisibility(View.VISIBLE);
        pointer.invalidate();
        pointer.removeCallbacks(hide);
        pointer.postDelayed(hide, 5000);
    }

    private View target() { return video != null ? video : web; }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (web == null) return super.dispatchKeyEvent(e);
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (x < 0) { x = root.getWidth() / 2f; y = root.getHeight() / 2f; }
        float step = d * Math.min(40, 10 + e.getRepeatCount() * 3);
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (down) move(-step, 0); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) move(step, 0); return true;
            case KeyEvent.KEYCODE_DPAD_UP: if (down) move(0, -step); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: if (down) move(0, step); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (down && e.getRepeatCount() == 0) {
                    // a hidden pointer only comes back on the first press
                    if (pointer.getVisibility() == View.VISIBLE) {
                        pressing = true;
                        downTime = SystemClock.uptimeMillis();
                        touch(MotionEvent.ACTION_DOWN);
                    }
                    showPointer();
                } else if (!down && pressing) {
                    pressing = false;
                    touch(MotionEvent.ACTION_UP);
                    showPointer();
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!down) {
                    if (video != null) closeVideo();
                    else if (web.canGoBack()) web.goBack();
                    else finish();
                }
                return true;
            case KeyEvent.KEYCODE_MENU: if (down) web.reload(); return true;
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP: if (down) wheel(3); return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN: if (down) wheel(-3); return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE: if (down) media("v.paused?v.play():v.pause()"); return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND: if (down) media("v.currentTime-=10"); return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: if (down) media("v.currentTime+=10"); return true;
            default: return super.dispatchKeyEvent(e);
        }
    }

    private void media(String action) {
        web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){" + action + "}})()", null);
    }

    /** Moves the pointer; pushing against the top or bottom edge scrolls the page. */
    private void move(float dx, float dy) {
        float edge = 24 * d;
        x = Math.max(0, Math.min(root.getWidth() - 1, x + dx));
        float ny = y + dy;
        if (ny < edge && dy < 0) wheel(1);
        else if (ny > root.getHeight() - edge && dy > 0) wheel(-1);
        y = Math.max(edge / 2, Math.min(root.getHeight() - edge / 2, ny));
        mouse(MotionEvent.ACTION_HOVER_MOVE, 0);
        showPointer();
    }

    private void wheel(float amount) { mouse(MotionEvent.ACTION_SCROLL, amount); }

    private void mouse(int action, float scroll) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.id = 0;
        p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = x < 0 ? root.getWidth() / 2f : x;
        c.y = y < 0 ? root.getHeight() / 2f : y;
        c.setAxisValue(MotionEvent.AXIS_VSCROLL, scroll);
        long now = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(now, now, action, 1, new MotionEvent.PointerProperties[] { p },
                new MotionEvent.PointerCoords[] { c }, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        target().dispatchGenericMotionEvent(ev);
        ev.recycle();
    }

    private void touch(int action) {
        MotionEvent ev = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        target().dispatchTouchEvent(ev);
        ev.recycle();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }

    private class Pointer extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();

        Pointer(Context c) {
            super(c);
            float u = d * 1.4f;
            arrow.lineTo(0, 18 * u);
            arrow.lineTo(5 * u, 14 * u);
            arrow.lineTo(8 * u, 21 * u);
            arrow.lineTo(11 * u, 19.5f * u);
            arrow.lineTo(8 * u, 13 * u);
            arrow.lineTo(14 * u, 13 * u);
            arrow.close();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.translate(x < 0 ? getWidth() / 2f : x, y < 0 ? getHeight() / 2f : y);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawPath(arrow, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * d);
            paint.setColor(Color.BLACK);
            canvas.drawPath(arrow, paint);
        }
    }
}
