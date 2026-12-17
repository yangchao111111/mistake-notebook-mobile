package work.shys.mistakenotebook;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {
    private static final String PREF_NAME = "mistake_notebook_prefs";
    private static final String KEY_LAN_URL = "lan_url";
    private static final String KEY_REMOTE_URL = "remote_url";

    private static final String DEFAULT_LAN_URL = "http://192.168.1.10:19888";
    private static final String DEFAULT_REMOTE_URL = "https://ct.sh-ys.work";

    private static final int FILE_CHOOSER_REQ = 1001;
    private static final int CAMERA_PERM_REQ = 1002;

    private WebView webView;
    private LinearLayout splashView;
    private TextView splashStatusText;
    private TextView pillStatusText;
    private SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private String lanUrl;
    private String remoteUrl;
    private String currentLoadedUrl = "";
    private int loadSeq = 0;
    private boolean lanCommitted = false;
    private boolean updateCheckedThisLaunch = false;
    private long pendingDownloadId = -1L;

    private ValueCallback<Uri[]> filePathCallback;
    private Uri cameraImageUri;

    private final BroadcastReceiver downloadReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
            if (id != -1L && id == pendingDownloadId) {
                pendingDownloadId = -1L;
                installDownloadedApk(id);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        lanUrl = prefs.getString(KEY_LAN_URL, DEFAULT_LAN_URL);
        remoteUrl = prefs.getString(KEY_REMOTE_URL, DEFAULT_REMOTE_URL);
        if (remoteUrl == null || remoteUrl.trim().isEmpty()) {
            remoteUrl = DEFAULT_REMOTE_URL;
            prefs.edit().putString(KEY_REMOTE_URL, remoteUrl).apply();
        }

        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(downloadReceiver, filter);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#EFF6FF"));

        // 1. WebView
        webView = new WebView(this);
        setupWebView(webView);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // 2. Splash Overlay
        splashView = new LinearLayout(this);
        splashView.setOrientation(LinearLayout.VERTICAL);
        splashView.setGravity(Gravity.CENTER);
        splashView.setBackgroundColor(Color.parseColor("#EFF6FF"));

        TextView logoIcon = new TextView(this);
        logoIcon.setText("📒");
        logoIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 56);
        logoIcon.setGravity(Gravity.CENTER);
        splashView.addView(logoIcon);

        TextView titleTv = new TextView(this);
        titleTv.setText("宝贝错题收纳集");
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        titleTv.setTextColor(Color.parseColor("#2563EB"));
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setPadding(0, dp(10), 0, dp(8));
        splashView.addView(titleTv);

        splashStatusText = new TextView(this);
        splashStatusText.setText("正在极速连接家里内网...");
        splashStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        splashStatusText.setTextColor(Color.parseColor("#475569"));
        splashStatusText.setGravity(Gravity.CENTER);
        splashView.addView(splashStatusText);

        root.addView(splashView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // 3. Compact Floating Pill (Bottom-Right)
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10), dp(4), dp(6), dp(4));

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#E8FFFFFF"));
        pillBg.setCornerRadius(dp(99));
        pillBg.setStroke(dp(1), Color.parseColor("#BFDBFE"));
        pill.setBackground(pillBg);
        pill.setElevation(dp(4));

        pillStatusText = new TextView(this);
        pillStatusText.setText("连接中...");
        pillStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pillStatusText.setTextColor(Color.parseColor("#334155"));
        pillStatusText.setPadding(0, 0, dp(6), 0);
        pill.addView(pillStatusText);

        TextView refreshBtn = makeMiniCircleBtn("🔄");
        refreshBtn.setOnClickListener(v -> autoDetectAndLoad());
        pill.addView(refreshBtn);

        TextView settingsBtn = makeMiniCircleBtn("🌐");
        LinearLayout.LayoutParams sLp = (LinearLayout.LayoutParams) settingsBtn.getLayoutParams();
        sLp.leftMargin = dp(6);
        settingsBtn.setLayoutParams(sLp);
        settingsBtn.setOnClickListener(v -> showUrlSettingsDialog());
        pill.addView(settingsBtn);

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        pillLp.gravity = Gravity.BOTTOM | Gravity.END;
        pillLp.rightMargin = dp(12);
        pillLp.bottomMargin = dp(14);
        root.addView(pill, pillLp);

        setContentView(root);
        autoDetectAndLoad();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(downloadReceiver);
        } catch (Exception ignored) {}
    }

    private TextView makeMiniCircleBtn(String label) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#DBEAFE"));
        bg.setShape(GradientDrawable.OVAL);
        btn.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
        btn.setLayoutParams(lp);
        return btn;
    }

    private void setupWebView(WebView wv) {
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUserAgentString(
                ws.getUserAgentString()
                        + " MistakeNotebookNative/" + getLocalVersionName()
                        + " Build/" + getLocalVersionCode()
        );

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);

        wv.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            if (url == null || url.trim().isEmpty()) return;
            boolean isApk = url.contains("/api/app/download/android")
                    || url.toLowerCase().endsWith(".apk")
                    || "application/vnd.android.package-archive".equalsIgnoreCase(mimetype);
            if (isApk) {
                startApkDownload(url, "latest");
            } else {
                startGeneralDownload(url, contentDisposition, mimetype);
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView webView,
                    ValueCallback<Uri[]> filePathCallback,
                    FileChooserParams fileChooserParams
            ) {
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = filePathCallback;

                Intent contentIntent = new Intent(Intent.ACTION_GET_CONTENT);
                contentIntent.addCategory(Intent.CATEGORY_OPENABLE);
                String[] accepts = fileChooserParams != null ? fileChooserParams.getAcceptTypes() : null;
                boolean wantsImage = false;
                if (accepts != null && accepts.length > 0 && accepts[0] != null && !accepts[0].trim().isEmpty()) {
                    if (accepts.length == 1) {
                        contentIntent.setType(accepts[0].trim());
                    } else {
                        contentIntent.setType("*/*");
                        contentIntent.putExtra(Intent.EXTRA_MIME_TYPES, accepts);
                    }
                    for (String a : accepts) {
                        if (a != null && (a.contains("image") || a.equals("*/*"))) {
                            wantsImage = true;
                            break;
                        }
                    }
                } else {
                    contentIntent.setType("*/*");
                    wantsImage = true;
                }
                if (fileChooserParams != null && fileChooserParams.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    contentIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }

                List<Intent> extraIntents = new ArrayList<>();
                cameraImageUri = null;
                if (wantsImage) {
                    if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.CAMERA)
                            != PackageManager.PERMISSION_GRANTED) {
                        ActivityCompat.requestPermissions(
                                MainActivity.this,
                                new String[]{Manifest.permission.CAMERA},
                                CAMERA_PERM_REQ
                        );
                    }
                    try {
                        File photoFile = new File(getCacheDir(), "capture_" + System.currentTimeMillis() + ".jpg");
                        cameraImageUri = FileProvider.getUriForFile(
                                MainActivity.this,
                                getPackageName() + ".fileprovider",
                                photoFile
                        );
                        Intent camIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        camIntent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
                        camIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        extraIntents.add(camIntent);
                    } catch (Exception ignored) {
                        cameraImageUri = null;
                    }
                }

                Intent chooser = Intent.createChooser(contentIntent, "选择拍照或文件");
                if (!extraIntents.isEmpty()) {
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toArray(new Intent[0]));
                }
                try {
                    startActivityForResult(chooser, FILE_CHOOSER_REQ);
                    return true;
                } catch (Exception e) {
                    MainActivity.this.filePathCallback = null;
                    Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                if (url != null && url.startsWith(normalizeUrl(lanUrl))) {
                    lanCommitted = true;
                }
                splashView.setVisibility(View.GONE);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                splashView.setVisibility(View.GONE);
                CookieManager.getInstance().flush();
                if (!updateCheckedThisLaunch && !currentLoadedUrl.isEmpty()) {
                    updateCheckedThisLaunch = true;
                    checkAppUpdate(currentLoadedUrl, false);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) {
                    final String targetRemote = normalizeUrl(remoteUrl);
                    final String targetLan = normalizeUrl(lanUrl);
                    if (targetLan.equals(currentLoadedUrl) && !targetRemote.isEmpty()) {
                        lanCommitted = false;
                        pillStatusText.setText("🌐 外网通道");
                        splashStatusText.setText("正在切换外网通道...");
                        currentLoadedUrl = targetRemote;
                        webView.loadUrl(targetRemote);
                    } else {
                        splashView.setVisibility(View.GONE);
                        pillStatusText.setText("⚠️ 点🔄重试");
                    }
                }
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQ && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK) {
                if (data == null || (data.getData() == null && data.getClipData() == null)) {
                    if (cameraImageUri != null) {
                        results = new Uri[]{cameraImageUri};
                    }
                } else if (data.getClipData() != null) {
                    ClipData clip = data.getClipData();
                    int count = clip.getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        results[i] = clip.getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
            cameraImageUri = null;
        }
    }

    private void autoDetectAndLoad() {
        final String targetLan = normalizeUrl(lanUrl);
        final String targetRemote = normalizeUrl(remoteUrl);
        final int seq = ++loadSeq;
        lanCommitted = false;

        if (!targetLan.isEmpty()) {
            // 默认直接以家里内网打开（0 毫秒等待）
            splashView.setVisibility(View.VISIBLE);
            splashStatusText.setText("正在连接家里内网...");
            pillStatusText.setText("🏠 家里内网");
            currentLoadedUrl = targetLan;
            webView.loadUrl(targetLan);

            if (!targetRemote.isEmpty()) {
                new Thread(() -> {
                    if (!probeHealth(targetLan, 900)) {
                        mainHandler.post(() -> {
                            if (loadSeq == seq && !lanCommitted && targetLan.equals(currentLoadedUrl)) {
                                pillStatusText.setText("🌐 外网通道");
                                splashStatusText.setText("不在家，正在切换外网通道...");
                                currentLoadedUrl = targetRemote;
                                webView.loadUrl(targetRemote);
                            }
                        });
                    }
                }).start();
            }
            return;
        }

        if (!targetRemote.isEmpty()) {
            splashView.setVisibility(View.VISIBLE);
            splashStatusText.setText("正在连接外网通道...");
            pillStatusText.setText("🌐 外网通道");
            currentLoadedUrl = targetRemote;
            webView.loadUrl(targetRemote);
        } else {
            splashView.setVisibility(View.VISIBLE);
            splashStatusText.setText("请点击右下角 🌐 设置网址");
        }
    }

    private int getLocalVersionCode() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) info.getLongVersionCode();
            }
            return info.versionCode;
        } catch (Exception e) {
            return 4;
        }
    }

    private String getLocalVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName;
        } catch (Exception e) {
            return "1.4.0";
        }
    }

    private void checkAppUpdate(String baseUrl, boolean showLatestToast) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(baseUrl + "/api/app/version?_=" + System.currentTimeMillis());
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                if (conn.getResponseCode() != 200) return;
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject json = new JSONObject(sb.toString());
                if (!json.optBoolean("ok", false)) return;
                int serverCode = json.optInt("version_code", json.optInt("build_number", 0));
                String serverName = json.optString("version_name", json.optString("app_version", ""));
                String apkRel = json.optString("apk_url", json.optString("android_apk_url", ""));
                String changelog = json.optString("changelog", json.optString("release_notes", "优化体验与新功能"));

                if (serverCode > getLocalVersionCode() && !apkRel.isEmpty()) {
                    String fullApkUrl = apkRel.startsWith("http") ? apkRel : (baseUrl + apkRel);
                    mainHandler.post(() -> showUpdateDialog(serverName, changelog, fullApkUrl));
                } else if (showLatestToast) {
                    mainHandler.post(() -> Toast.makeText(this, "当前已是最新版本 v" + getLocalVersionName(), Toast.LENGTH_SHORT).show());
                }
            } catch (Exception ignored) {
                if (showLatestToast) {
                    mainHandler.post(() -> Toast.makeText(this, "检查更新失败，请稍后重试", Toast.LENGTH_SHORT).show());
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private void showUpdateDialog(String versionName, String changelog, String fullApkUrl) {
        new AlertDialog.Builder(this)
                .setTitle("📒 发现新版本 v" + versionName)
                .setMessage(changelog + "\n\n点击立即在线下载并安装更新：")
                .setNegativeButton("稍后再说", null)
                .setPositiveButton("立即在线更新", (d, w) -> startApkDownload(fullApkUrl, versionName))
                .show();
    }

    private void startApkDownload(String fullApkUrl, String versionName) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(fullApkUrl));
            req.setTitle("宝贝错题收纳集 v" + versionName);
            req.setDescription("正在下载最新安装包...");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setMimeType("application/vnd.android.package-archive");
            req.setDestinationInExternalFilesDir(
                    this,
                    Environment.DIRECTORY_DOWNLOADS,
                    "mistake-notebook-" + versionName + ".apk"
            );
            pendingDownloadId = dm.enqueue(req);
            Toast.makeText(this, "正在后台下载新版本，完成后自动拉起安装...", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(fullApkUrl)));
            } catch (Exception ex) {
                Toast.makeText(this, "启动下载失败: " + ex.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void startGeneralDownload(String url, String contentDisposition, String mimetype) {
        try {
            String filename = URLUtil.guessFileName(url, contentDisposition, mimetype);
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) req.addRequestHeader("Cookie", cookie);
            req.setTitle(filename);
            req.setDescription("正在下载文件...");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename);
            dm.enqueue(req);
            Toast.makeText(this, "已开始下载：" + filename, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ex) {
                Toast.makeText(this, "下载失败: " + ex.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void installDownloadedApk(long downloadId) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            Uri apkUri = dm.getUriForDownloadedFile(downloadId);
            if (apkUri == null) return;
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "下载完成，请在通知栏点击安装", Toast.LENGTH_LONG).show();
        }
    }

    private boolean probeHealth(String baseUrl, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(baseUrl + "/api/health");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setUseCaches(false);
            int code = conn.getResponseCode();
            return code >= 200 && code < 400;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String normalizeUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private void showUrlSettingsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(6));

        TextView verTv = new TextView(this);
        verTv.setText("当前客户端版本：v" + getLocalVersionName() + "（网页内容实时自动更新）");
        verTv.setTextColor(Color.parseColor("#2563EB"));
        verTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        verTv.setPadding(0, 0, 0, dp(10));
        box.addView(verTv);

        TextView l1 = new TextView(this);
        l1.setText("家里内网地址（优先连接）");
        l1.setTextColor(Color.parseColor("#475569"));
        l1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(l1);

        EditText etLan = new EditText(this);
        etLan.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etLan.setText(lanUrl);
        etLan.setHint(DEFAULT_LAN_URL);
        box.addView(etLan);

        TextView l2 = new TextView(this);
        l2.setText("外网地址（远程访问）");
        l2.setTextColor(Color.parseColor("#475569"));
        l2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        l2.setPadding(0, dp(12), 0, 0);
        box.addView(l2);

        EditText etRemote = new EditText(this);
        etRemote.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etRemote.setText(remoteUrl);
        etRemote.setHint(DEFAULT_REMOTE_URL);
        box.addView(etRemote);

        new AlertDialog.Builder(this)
                .setTitle("🌐 连接设置与在线更新")
                .setView(box)
                .setNeutralButton("检查App更新", (d, w) -> {
                    String target = !currentLoadedUrl.isEmpty() ? currentLoadedUrl : normalizeUrl(lanUrl);
                    checkAppUpdate(target, true);
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并重连", (dialog, which) -> {
                    lanUrl = normalizeUrl(etLan.getText().toString());
                    remoteUrl = normalizeUrl(etRemote.getText().toString());
                    if (lanUrl.isEmpty()) lanUrl = DEFAULT_LAN_URL;
                    prefs.edit()
                            .putString(KEY_LAN_URL, lanUrl)
                            .putString(KEY_REMOTE_URL, remoteUrl)
                            .apply();
                    Toast.makeText(this, "已保存，正在重新连接...", Toast.LENGTH_SHORT).show();
                    autoDetectAndLoad();
                })
                .show();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }
}
