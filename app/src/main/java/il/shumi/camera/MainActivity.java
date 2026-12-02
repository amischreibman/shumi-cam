package il.shumi.camera;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.SystemBarStyle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.IOException;
import java.io.InputStream;

/**
 * Single-screen app: a WebView that runs the bundled camera/viewer page.
 * The page is served from the app assets under a fake https origin so that
 * the browser treats it as a secure context (required for camera access).
 */
public class MainActivity extends ComponentActivity {

    private static final String ORIGIN_HOST = "shumicam.app";
    private static final String START_URL = "https://" + ORIGIN_HOST + "/index.html";
    private static final String[] PERMS = {
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
    };
    /** Time window for the second Back press that closes the app in camera mode */
    private static final long BACK_CONFIRM_MS = 2500;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private WebView web;
    private WindowInsetsControllerCompat barsController;
    private OnBackPressedCallback backCallback;
    private ActivityResultLauncher<String[]> permLauncher;
    private PermissionRequest pendingWebRequest;
    private UpdateHelper updates;

    /** Current page mode reported by the page: "home", "camera", "viewer", "viewer-fs" */
    private String mode = "home";
    /** Texts shown by the Android side, replaced by the page in the chosen language */
    private volatile String backToastText = "לסגירת המצלמה יש ללחוץ שוב על חזור";
    private volatile String shareTitleText = "שליחת הקוד";
    /** True while the status and navigation bars are hidden (dimmed camera or full-screen viewing) */
    private boolean immersive = false;

    /** Re-arms the Back interception after the camera-mode confirmation window ends */
    private final Runnable rearmBack = this::updateBackCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Draw behind the system bars (enforced from SDK 35). The page is dark, so bar icons stay light.
        EdgeToEdge.enable(this,
                SystemBarStyle.dark(Color.TRANSPARENT),
                SystemBarStyle.dark(Color.TRANSPARENT));
        super.onCreate(savedInstanceState);

        // Keep the screen on for as long as the app is open
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        permLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                result -> onPermissionsResult());

        root = new FrameLayout(this);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.page_background));
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        // Google Play in-app updates; never interrupt a running camera or viewer
        updates = new UpdateHelper(this, () -> !"home".equals(mode));

        setupInsets();
        setupBackHandling();
        setupWebView();

        web.loadUrl(START_URL);
    }

    /**
     * Keep the page clear of the status bar, navigation bar, display cutout and keyboard.
     * While the bars are hidden for full-screen use, the page fills the whole screen.
     */
    private void setupInsets() {
        barsController = WindowCompat.getInsetsController(getWindow(), root);
        barsController.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            int types = WindowInsetsCompat.Type.ime();
            if (!immersive) {
                types |= WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout();
            }
            Insets i = insets.getInsets(types);
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    /**
     * Back handling that supports predictive back (SDK 36).
     * The callback is enabled only in modes where Back must not close the app,
     * so in every other mode the system plays the predictive "back to home" animation.
     */
    private void setupBackHandling() {
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if ("viewer-fs".equals(mode)) {
                    // In full-screen viewing, Back leaves full screen instead of closing the app
                    web.evaluateJavascript("window.exitFs && window.exitFs()", null);
                } else if ("camera".equals(mode)) {
                    // In camera mode, require a second press so the camera is not stopped by accident.
                    // Disable the callback briefly: a second Back in this window goes to the system.
                    Toast.makeText(MainActivity.this, backToastText,
                            Toast.LENGTH_SHORT).show();
                    setEnabled(false);
                    ui.removeCallbacks(rearmBack);
                    ui.postDelayed(rearmBack, BACK_CONFIRM_MS);
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
    }

    /** Intercept Back only in the modes that need special handling */
    private void updateBackCallback() {
        backCallback.setEnabled("viewer-fs".equals(mode) || "camera".equals(mode));
    }

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);

        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebViewClient(new WebViewClient() {
            // Serve the app files from the bundled assets
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (!ORIGIN_HOST.equals(u.getHost())) return null;
                String path = u.getPath();
                if (path == null || path.equals("/")) path = "/index.html";
                String mime = path.endsWith(".js") ? "application/javascript" : "text/html";
                try {
                    InputStream in = getAssets().open(path.substring(1));
                    return new WebResourceResponse(mime, "utf-8", in);
                } catch (IOException e) {
                    return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, null);
                }
            }

            // Open any outside link (e.g. WhatsApp) in the matching app (Android 7+)
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return openExternal(req.getUrl());
            }

            // Same as above for Android 6, which only calls the older method
            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return openExternal(Uri.parse(url));
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            // The page asks for camera/microphone: grant it once Android permissions are in place
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    if (hasPerms()) {
                        request.grant(request.getResources());
                    } else {
                        pendingWebRequest = request;
                        permLauncher.launch(PERMS);
                    }
                });
            }
        });
    }

    /** Returns true when the link was handed to another app */
    private boolean openExternal(Uri u) {
        if (ORIGIN_HOST.equals(u.getHost())) return false;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception ignored) {
            // No app can open this link
        }
        return true;
    }

    private boolean hasPerms() {
        for (String p : PERMS) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    /** Answer the page's pending camera request after the Android permission dialog closes */
    private void onPermissionsResult() {
        if (pendingWebRequest == null) return;
        boolean cam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
        if (cam) pendingWebRequest.grant(pendingWebRequest.getResources());
        else pendingWebRequest.deny();
        pendingWebRequest = null;
    }

    /** Hide or show the status and navigation bars */
    private void setBarsHidden(boolean on) {
        immersive = on;
        if (on) barsController.hide(WindowInsetsCompat.Type.systemBars());
        else barsController.show(WindowInsetsCompat.Type.systemBars());
        ViewCompat.requestApplyInsets(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updates.onResume();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        updates.onDestroy();
        if (web != null) web.destroy();
        super.onDestroy();
    }

    /** Small bridge the page calls through window.Android (called on a background thread) */
    private class Bridge {
        @JavascriptInterface
        public void setMode(final String m) {
            runOnUiThread(() -> {
                mode = m;
                ui.removeCallbacks(rearmBack);
                updateBackCallback();
                updates.onModeChanged();
            });
        }

        // App version shown on the home screen
        @JavascriptInterface
        public String getAppVersion() { return BuildConfig.VERSION_NAME; }

        // Automatic update check on launch (on by default)
        @JavascriptInterface
        public boolean isAutoUpdateCheck() { return updates.isAutoCheck(); }

        // Language chosen on the page (he/en/ru/de/fr) for the update messages
        @JavascriptInterface
        public void setLanguage(String lang) { updates.setLanguage(lang); }

        @JavascriptInterface
        public void setAutoUpdateCheck(final boolean on) { updates.setAutoCheck(on); }

        // Manual "check for updates" button
        @JavascriptInterface
        public void checkForUpdates() { runOnUiThread(() -> updates.checkNow()); }

        // Play Store page, where automatic installation of updates is set
        @JavascriptInterface
        public void openStorePage() { runOnUiThread(() -> updates.openStorePage()); }

        // Dim the screen to save battery while the camera keeps running
        @JavascriptInterface
        public void setDim(final boolean dim) {
            runOnUiThread(() -> {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = dim ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
                getWindow().setAttributes(lp);
                // Hide status and navigation bars so the whole screen is black
                setBarsHidden(dim);
            });
        }

        // Hide or show the status and navigation bars for full-screen viewing
        @JavascriptInterface
        public void setFullscreen(final boolean on) {
            runOnUiThread(() -> setBarsHidden(on));
        }

        // The page passes the Back toast and share sheet title in the chosen language
        @JavascriptInterface
        public void setUiStrings(String backToast, String shareTitle) {
            if (backToast != null && !backToast.isEmpty()) backToastText = backToast;
            if (shareTitle != null && !shareTitle.isEmpty()) shareTitleText = shareTitle;
        }

        // Open the Android share sheet (WhatsApp etc.)
        @JavascriptInterface
        public void share(final String text) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, shareTitleText));
            });
        }
    }
}
