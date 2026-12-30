package app.ownit.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * TikTok, Instagram or YouTube inside OwnIt, so you don't need their apps.
 * It opens the website of the platform straight on your search, keeps a quiet timer at the top,
 * and covers the page with "Time's up" when your minutes are over, like the Guard does for the real apps.
 * During a search visit, the endless feeds (TikTok For You, Reels, Explore, YouTube's home and Shorts feed)
 * send you back to your results.
 */
public class InAppActivity extends Activity {
    /** True while this screen is in front, so the Guard leaves the "Time's up" moment to it. */
    static volatile boolean visible = false;

    private static final String EXTRA_PLATFORM = "platform";
    private static final String EXTRA_URL = "url";
    private static final int COUNTDOWN_SECONDS = 8;
    private static final int PICK_FILE = 41;

    private static final int NAVY = Color.parseColor("#12224A");
    private static final int MILKY = Color.parseColor("#F2EFE6");
    private static final int MUTED = Color.parseColor("#A3AECF");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private FrameLayout stage;
    private TextView clock;
    private TextView what;
    private View barFill;
    private View cover;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private ValueCallback<Uri[]> fileCallback;
    private String platform = "tiktok";
    private String startUrl = "";
    private long until = 0;
    private long startedAt = 0;
    private int secondsLeft = 0;

    /** Opens a platform inside OwnIt. The visit (platform, minutes, search) must already be allowed in GuardState. */
    static void open(Context c, String platform, String url) {
        Intent i = new Intent(c, InAppActivity.class);
        i.putExtra(EXTRA_PLATFORM, platform);
        i.putExtra(EXTRA_URL, url);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        c.startActivity(i);
    }

    /** The platforms that can open inside OwnIt. */
    static boolean supports(String platform) {
        return "tiktok".equals(platform) || "instagram".equals(platform) || "youtube".equals(platform);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.setStatusBarColor(NAVY);
        w.setNavigationBarColor(NAVY);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(NAVY);
        page.addView(topBar());
        page.addView(timeBar());

        stage = new FrameLayout(this);
        web = new WebView(this);
        setUpWeb();
        stage.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(page);

        readIntent(getIntent());
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl(startUrl);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String before = startUrl;
        readIntent(intent);
        removeCover();
        if (!startUrl.equals(before)) web.loadUrl(startUrl);
    }

    private void readIntent(Intent intent) {
        String p = intent.getStringExtra(EXTRA_PLATFORM);
        String u = intent.getStringExtra(EXTRA_URL);
        if (p != null && !p.isEmpty()) platform = p;
        if (u != null && u.startsWith("https://")) startUrl = u;
        if (startUrl.isEmpty()) startUrl = GuardState.url(this);
        until = GuardState.until(this);
        startedAt = System.currentTimeMillis();
        String q = GuardState.intent(this);
        what.setText("search".equals(GuardState.kind(this)) && !q.isEmpty() ? "\u201C" + q + "\u201D" : GuardState.nameFor(platform));
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        web.onResume();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        web.onPause();
        handler.removeCallbacks(tick);
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onDestroy() {
        visible = false;
        handler.removeCallbacksAndMessages(null);
        if (web != null) { web.stopLoading(); web.destroy(); }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (cover != null) return;
        if (fullscreenView != null) { exitFullscreen(); return; }
        if (web.canGoBack()) web.goBack();
        else backToOwnIt(null);
    }

    // ---------------------------------------------------------------- the page

    private void setUpWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        // Look like the phone's own Chrome, so the sites show their normal mobile pages.
        String ua = s.getUserAgentString().replace("; wv", "").replaceAll("Version/\\d+(\\.\\d+)* ", "");
        s.setUserAgentString(ua);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        web.setBackgroundColor(NAVY);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return handleLink(req.getUrl());
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                keepOnSearch(url);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullscreenView != null) { callback.onCustomViewHidden(); return; }
                fullscreenView = view;
                fullscreenCallback = callback;
                stage.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }

            @Override
            public void onHideCustomView() { exitFullscreen(); }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), PICK_FILE);
                    return true;
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_FILE || fileCallback == null) return;
        fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
        fileCallback = null;
    }

    private void exitFullscreen() {
        if (fullscreenView == null) return;
        stage.removeView(fullscreenView);
        fullscreenView = null;
        if (fullscreenCallback != null) fullscreenCallback.onCustomViewHidden();
        fullscreenCallback = null;
    }

    /** The platform's own pages (and its sign-in pages) stay here. Its "open the app" links are ignored. */
    private boolean handleLink(Uri uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme();
        if (!scheme.equals("https") && !scheme.equals("http")) return true;
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        if (allowedHost(host)) return false;
        // Anything else (a link in a bio, a shop) opens in the phone's browser.
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, uri);
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) { }
        return true;
    }

    private boolean allowedHost(String host) {
        switch (platform) {
            case "youtube":
                return ends(host, "youtube.com") || ends(host, "youtu.be") || ends(host, "google.com") || ends(host, "googleusercontent.com") || ends(host, "gstatic.com") || ends(host, "ytimg.com");
            case "instagram":
                return ends(host, "instagram.com") || ends(host, "facebook.com") || ends(host, "fbcdn.net") || ends(host, "cdninstagram.com");
            default:
                return ends(host, "tiktok.com") || ends(host, "tiktokv.com") || ends(host, "tiktokcdn.com") || ends(host, "google.com") || ends(host, "facebook.com") || ends(host, "apple.com");
        }
    }

    private static boolean ends(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    /** On a search visit, an endless feed sends you back to your results. */
    private void keepOnSearch(String url) {
        if (url == null || !"search".equals(GuardState.kind(this)) || cover != null) return;
        if (System.currentTimeMillis() - startedAt < 2500) return;   // let the first page settle
        Uri u = Uri.parse(url);
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase();
        String path = u.getPath() == null ? "/" : u.getPath();
        boolean feed;
        switch (platform) {
            case "youtube":
                feed = ends(host, "youtube.com") && (path.equals("/") || path.equals("") || path.equals("/shorts") || path.equals("/shorts/") || path.startsWith("/feed/"));
                break;
            case "instagram":
                feed = ends(host, "instagram.com") && (path.equals("/") || path.equals("") || path.startsWith("/reels") || path.equals("/explore/") || path.equals("/explore"));
                break;
            default:
                feed = ends(host, "tiktok.com") && (path.equals("/") || path.equals("") || path.startsWith("/foryou") || path.startsWith("/following") || path.startsWith("/explore"));
        }
        if (!feed || startUrl.isEmpty()) return;
        handler.post(() -> web.loadUrl(startUrl));
    }

    // ---------------------------------------------------------------- the timer

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long saved = GuardState.until(InAppActivity.this);
            if (saved > until) until = saved;             // "2 more minutes" or a new visit
            long left = until - System.currentTimeMillis();
            if (left <= 0) { timeUp(); return; }
            clock.setText(fmt(left));
            long total = Math.max(1, until - startedAt);
            float frac = Math.max(0f, Math.min(1f, left / (float) total));
            ViewGroup.LayoutParams lp = barFill.getLayoutParams();
            int full = ((View) barFill.getParent()).getWidth();
            lp.width = Math.round(full * frac);
            barFill.setLayoutParams(lp);
            handler.postDelayed(this, 500);
        }
    };

    private static String fmt(long ms) {
        long t = Math.max(0, (ms + 999) / 1000);
        return (t / 60) + ":" + (t % 60 < 10 ? "0" : "") + (t % 60);
    }

    private void timeUp() {
        if (cover != null) return;
        if (fullscreenView != null) exitFullscreen();
        web.onPause();   // stops the video while the cover shows
        GuardState.expire(this);
        clock.setText("0:00");
        showTimeUp();
    }

    private void showTimeUp() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.parseColor("#FA12224A"));
        int pad = dp(28);
        box.setPadding(pad, pad, pad, pad);
        box.setClickable(true);

        String kind = GuardState.kind(this);
        String intent = GuardState.intent(this);
        box.addView(text("Time's up", 34, MILKY, Fonts.medium(this)));
        box.addView(text("search".equals(kind) && !intent.isEmpty()
                ? "Your time for \u201C" + intent + "\u201D is over."
                : "Your scrolling time is over.", 17, MUTED, Fonts.regular(this)));
        TextView countdown = text("Taking you back to OwnIt in " + COUNTDOWN_SECONDS + "\u2026", 15, MILKY, Fonts.regular(this));
        box.addView(countdown);

        Button back = button("Back to OwnIt", true);
        back.setOnClickListener(v -> backToOwnIt("timeup"));
        box.addView(back);
        if (!GuardState.extended(this)) {
            Button more = button("I need 2 more minutes", false);
            more.setOnClickListener(v -> {
                GuardState.extend(this, 2 * 60 * 1000L);
                until = GuardState.until(this);
                TimeUp.schedule(this, until);
                removeCover();
                web.onResume();
                handler.removeCallbacks(tick);
                handler.post(tick);
            });
            box.addView(more);
        }
        stage.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cover = box;
        buzz();
        secondsLeft = COUNTDOWN_SECONDS;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (cover != box) return;
                secondsLeft--;
                if (secondsLeft <= 0) { backToOwnIt("timeup"); return; }
                countdown.setText("Taking you back to OwnIt in " + secondsLeft + "\u2026");
                handler.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private void removeCover() {
        if (cover == null) return;
        stage.removeView(cover);
        cover = null;
    }

    /** Goes back to OwnIt. The visit keeps running unless time is up; OwnIt's own screen has "I'm done". */
    private void backToOwnIt(String action) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (action != null) i.putExtra("ownit_action", action);
        try { startActivity(i); } catch (Exception ignored) { }
        finish();
    }

    private void buzz() {
        try {
            long[] pattern = {0, 400, 180, 400, 180, 700};
            Vibrator v;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                v = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (v != null) v.vibrate(VibrationEffect.createWaveform(pattern, -1));
        } catch (Exception ignored) { }
        try {
            Ringtone r = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION));
            if (r != null) r.play();
        } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------- the frame

    private View topBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(6), dp(16), dp(6));
        bar.setBackgroundColor(NAVY);

        TextView back = new TextView(this);
        back.setText("\u2039  OwnIt");
        back.setTextColor(MILKY);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        back.setTypeface(Fonts.medium(this));
        back.setPadding(dp(10), dp(10), dp(14), dp(10));
        back.setContentDescription("Back to OwnIt");
        back.setOnClickListener(v -> backToOwnIt(null));
        bar.addView(back);

        what = new TextView(this);
        what.setTextColor(MUTED);
        what.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        what.setTypeface(Fonts.regular(this));
        what.setSingleLine(true);
        what.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(what, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clock = new TextView(this);
        clock.setTextColor(MILKY);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        clock.setTypeface(Fonts.regular(this));
        clock.setFontFeatureSettings("tnum");
        clock.setPadding(dp(12), 0, 0, 0);
        bar.addView(clock);
        return bar;
    }

    private View timeBar() {
        FrameLayout track = new FrameLayout(this);
        track.setBackgroundColor(Color.parseColor("#2B417C"));
        barFill = new View(this);
        barFill.setBackgroundColor(MILKY);
        track.addView(barFill, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
        track.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
        return track;
    }

    private TextView text(String s, int sp, int color, android.graphics.Typeface face) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(face);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        tv.setLayoutParams(lp);
        return tv;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTypeface(Fonts.medium(this));
        b.setTextColor(primary ? NAVY : MILKY);
        b.setStateListAnimator(null);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        if (primary) bg.setColor(MILKY);
        else { bg.setColor(Color.TRANSPARENT); bg.setStroke(dp(1), Color.parseColor("#4DF2EFE6")); }
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(280), dp(52));
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
