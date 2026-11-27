package io.github.emordnilap67.downloadaudio;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.media.MediaScannerConnection;
import android.media.RingtoneManager;
import android.provider.MediaStore;
import android.database.Cursor;
import android.content.ContentUris;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    static final String HOST = "downloadaudio.app";
    static final String ORIGIN = "https://downloadaudio.app/";

    static final String[][] ROOTS = {{"RingBox", "ringbox"}, {"AudioGrab", "audiograb", "audio grab"}};
    static final String[] AUDIO = {".mp3", ".m4a", ".ogg", ".opus", ".wav", ".aac", ".flac", ".amr", ".mid", ".midi"};
    static final int BG = Color.rgb(4, 16, 18);
    static final int REQ_NOTE = 5;

    private static volatile MainActivity live;
    private WebView web;
    private final Handler h = new Handler(Looper.getMainLooper());
    private String shared;
    private MediaPlayer player;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
                return in;
            }
        });
        web = new WebView(this);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setBackgroundColor(BG);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return serve(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !HOST.equals(r.getUrl().getHost());
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                recreate();
                return true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, new OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            back();
                        }
                    });
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTE);
        }
        live = this;
        shared(getIntent());
        web.loadUrl(ORIGIN);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        shared(i);
        js("window.onShared&&onShared()");
    }

    private void shared(Intent i) {
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return;
        String t = i.getStringExtra(Intent.EXTRA_TEXT);
        if (t != null && !t.trim().isEmpty()) shared = t.trim();
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = this;
        if (web != null) {
            web.onResume();
            js("window.onResumeApp&&onResumeApp()");
        }
    }

    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        stopPlaying();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (live == this) live = null;
        stopPlaying();
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        back();
    }

    private void back() {
        if (web == null) {
            moveTaskToBack(true);
            return;
        }
        web.evaluateJavascript("window.appBack?appBack():''", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String r) {
                if ("\"1\"".equals(r)) return;
                moveTaskToBack(true);
            }
        });
    }

    private void js(String code) {
        if (web != null) web.evaluateJavascript(code, null);
    }

    private static final Runnable CHANGED = new Runnable() {
        @Override
        public void run() {
            MainActivity a = live;
            if (a != null) a.js("window.onJobs&&onJobs()");
        }
    };

    static void changed() {
        MainActivity a = live;
        if (a == null) return;
        a.h.removeCallbacks(CHANGED);
        a.h.postDelayed(CHANGED, 250);
    }

    boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") == 0;
    }

    void askAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception ignored) {

                }
            }
        } else {
            requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE",
                    "android.permission.WRITE_EXTERNAL_STORAGE"}, REQ_NOTE + 1);
        }
    }

    static File root(int k) {
        File top = Environment.getExternalStorageDirectory();
        File[] kids = top.listFiles();
        if (kids != null) {
            for (File f : kids) {
                if (!f.isDirectory()) continue;
                String low = f.getName().toLowerCase(Locale.ROOT);
                for (int n = 1; n < ROOTS[k].length; n++) if (low.equals(ROOTS[k][n])) return f;
            }
        }
        return new File(top, ROOTS[k][0]);
    }

    private Uri mediaUri(File f) {
        try (Cursor c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, new String[]{MediaStore.Audio.Media._ID},
                MediaStore.Audio.Media.DATA + "=?", new String[]{f.getAbsolutePath()}, null)) {
            if (c != null && c.moveToFirst()) return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
        } catch (Exception ignored) {
        }
        return null;
    }

    static boolean inside(File f) {
        try {
            String p = f.getCanonicalPath();
            for (int k = 0; k < ROOTS.length; k++) {
                String r = root(k).getCanonicalPath();
                if (p.equals(r) || p.startsWith(r + File.separator)) return true;
            }
        } catch (Exception ignored) {

        }
        return false;
    }

    static boolean audio(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        if (low.startsWith(".")) return false;
        for (String e : AUDIO) if (low.endsWith(e)) return true;
        return false;
    }

    static String kind(File f) {
        String low = (f.getAbsolutePath() + "/").toLowerCase(Locale.ROOT);
        if (low.contains("/ringtones/")) return "ringtone";
        if (low.contains("/alarms/")) return "alarm";
        if (low.contains("/notifications/")) return "notification";
        return "";
    }

    static int countAudio(File dir) {
        String[] n = dir.list();
        int c = 0;
        if (n != null) for (String s : n) if (audio(s)) c++;
        return c;
    }

    static JSONObject folderJson(File d, String shown) throws Exception {
        JSONObject o = new JSONObject();
        o.put("path", d.getAbsolutePath());
        o.put("name", d.getName());
        o.put("shown", shown);
        o.put("exists", d.isDirectory());
        o.put("count", d.isDirectory() ? countAudio(d) : 0);
        o.put("kind", kind(d));
        o.put("nomedia", new File(d, ".nomedia").exists());
        return o;
    }

    static String foldersJson() {
        JSONArray out = new JSONArray();
        try {
            for (int k = 0; k < ROOTS.length; k++) {
                File r = root(k);
                JSONObject o = folderJson(r, r.getName());
                JSONArray subs = new JSONArray();
                File[] kids = r.listFiles();
                if (kids != null) {
                    Arrays.sort(kids, new Comparator<File>() {
                        @Override
                        public int compare(File a, File b) {
                            return a.getName().compareToIgnoreCase(b.getName());
                        }
                    });
                    for (File s : kids) {
                        if (!s.isDirectory() || s.getName().startsWith(".")) continue;
                        JSONObject so = folderJson(s, r.getName() + " / " + s.getName());
                        JSONArray deeper = new JSONArray();
                        File[] more = s.listFiles();
                        if (more != null) {
                            for (File t : more) {
                                if (t.isDirectory() && !t.getName().startsWith("."))
                                    deeper.put(folderJson(t, r.getName() + " / " + s.getName() + " / " + t.getName()));
                            }
                        }
                        so.put("subs", deeper);
                        subs.put(so);
                    }
                }
                o.put("subs", subs);
                out.put(o);
            }
        } catch (Exception ignored) {

        }
        return out.toString();
    }

    static String filesJson(String path) {
        JSONArray out = new JSONArray();
        File d = new File(path);
        if (!inside(d) || !d.isDirectory()) return out.toString();
        File[] kids = d.listFiles();
        if (kids == null) return out.toString();
        List<File> list = new ArrayList<File>();
        for (File f : kids) if (f.isFile() && audio(f.getName())) list.add(f);
        java.util.Collections.sort(list, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        try {
            for (File f : list) {
                JSONObject o = new JSONObject();
                o.put("name", f.getName());
                o.put("path", f.getAbsolutePath());
                o.put("size", f.length());
                o.put("time", f.lastModified());
                out.put(o);
            }
        } catch (Exception ignored) {

        }
        return out.toString();
    }

    static String safeName(String n) {
        if (n == null) return null;
        n = n.trim();
        if (n.isEmpty() || n.length() > 60 || n.startsWith(".") || n.matches(".*[/\\\\:*?\"<>|].*")) return null;
        return n;
    }

    void play(String path) {
        stopPlaying();
        File f = new File(path);
        if (!inside(f) || !f.isFile()) return;
        try {
            MediaPlayer p = new MediaPlayer();
            p.setDataSource(f.getAbsolutePath());
            p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    stopPlaying();
                    js("window.onPlayEnd&&onPlayEnd()");
                }
            });
            p.prepare();
            p.start();
            player = p;
        } catch (Exception e) {
            js("window.onPlayEnd&&onPlayEnd()");
        }
    }

    void stopPlaying() {
        MediaPlayer p = player;
        player = null;
        if (p == null) return;
        try {
            p.stop();
        } catch (Exception ignored) {

        }
        p.release();
    }

    class Bridge {
        @JavascriptInterface
        public boolean hasAccess() {
            return MainActivity.this.hasAccess();
        }

        @JavascriptInterface
        public void askAccess() {
            h.post(new Runnable() {
                @Override
                public void run() {
                    MainActivity.this.askAccess();
                }
            });
        }

        @JavascriptInterface
        public String folders() {
            return foldersJson();
        }

        @JavascriptInterface
        public String files(String path) {
            return filesJson(path);
        }

        @JavascriptInterface
        public String makeFolder(String parent, String name) {
            String n = safeName(name);
            if (n == null) return "a folder name cannot have / \\ : * ? \" < > | and cannot start with a dot";
            File p = new File(parent);
            if (!inside(p)) return "only inside RingBox or AudioGrab";
            File d = new File(p, n);
            if (d.isDirectory()) return "ok";
            return d.mkdirs() ? "ok" : "could not make the folder";
        }

        @JavascriptInterface
        public String download(String link, String folder, String shown, boolean playlist) {
            if (link == null || !link.trim().matches("(?is)https?://\\S+")) return "that is not a link";
            File d = new File(folder);
            if (!inside(d)) return "only into RingBox or AudioGrab";
            if (!MainActivity.this.hasAccess()) return "no file access - allow it in Settings";
            DownloadService.add(MainActivity.this, link.trim(), d.getAbsolutePath(), shown, playlist);
            return "ok";
        }

        @JavascriptInterface
        public String download2(String link, String folder, String shown, boolean playlist, String from, String to) {
            if (link == null || !link.trim().matches("(?is)https?://\\S+")) return "that is not a link";
            String t = "^\\d{1,2}(:\\d{1,2}){0,2}(\\.\\d+)?$";
            if (from != null && !from.trim().isEmpty() && !from.trim().matches(t)) return "From - type it like 1:05";
            if (to != null && !to.trim().isEmpty() && !to.trim().matches(t)) return "To - type it like 1:35";
            File d = new File(folder);
            if (!inside(d)) return "only into RingBox or AudioGrab";
            if (!MainActivity.this.hasAccess()) return "no file access - allow it in Settings";
            DownloadService.add(MainActivity.this, link.trim(), d.getAbsolutePath(), shown, playlist, from, to);
            return "ok";
        }

        @JavascriptInterface
        public String setSound(String path, String type) {
            if (!Settings.System.canWrite(MainActivity.this)) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {
                }
                return "allow";
            }
            final File f = new File(path);
            if (!inside(f) || !f.isFile()) return "that sound is not in RingBox or AudioGrab";
            final int kind = "alarm".equals(type) ? RingtoneManager.TYPE_ALARM : "notification".equals(type) ? RingtoneManager.TYPE_NOTIFICATION : RingtoneManager.TYPE_RINGTONE;
            MediaScannerConnection.scanFile(MainActivity.this, new String[]{f.getAbsolutePath()}, null, new MediaScannerConnection.OnScanCompletedListener() {
                @Override
                public void onScanCompleted(String p, Uri uri) {
                    if (uri == null) uri = mediaUri(f);
                    String r;
                    try {
                        if (uri == null) throw new Exception("Android has not listed the sound yet - try again in a moment");
                        RingtoneManager.setActualDefaultRingtoneUri(MainActivity.this, kind, uri);
                        r = "ok";
                    } catch (Exception e) {
                        r = e.getMessage() == null ? "it could not be set" : e.getMessage();
                    }
                    final String res = r;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (web != null) web.evaluateJavascript("window.onSoundSet&&onSoundSet(" + JSONObject.quote(res) + ")", null);
                        }
                    });
                }
            });
            return "working";
        }

        @JavascriptInterface
        public String jobs() {
            return DownloadService.json();
        }

        @JavascriptInterface
        public void stop(int id) {
            DownloadService.stop(id);
        }

        @JavascriptInterface
        public void clearDone() {
            DownloadService.clearDone();
        }

        @JavascriptInterface
        public String clipboard() {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                ClipData c = cm == null ? null : cm.getPrimaryClip();
                if (c == null || c.getItemCount() == 0) return "";
                CharSequence t = c.getItemAt(0).getText();
                return t == null ? "" : t.toString();
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public String takeShared() {
            String s = shared;
            shared = null;
            return s == null ? "" : s;
        }

        @JavascriptInterface
        public void play(final String path) {
            h.post(new Runnable() {
                @Override
                public void run() {
                    MainActivity.this.play(path);
                }
            });
        }

        @JavascriptInterface
        public void stopPlay() {
            h.post(new Runnable() {
                @Override
                public void run() {
                    stopPlaying();
                }
            });
        }

        @JavascriptInterface
        public String version() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "";
            }
        }
    }

    private WebResourceResponse serve(Uri u) {
        if (!HOST.equals(u.getHost())) return null;
        String p = u.getPath() == null ? "/" : u.getPath();
        try {
            if (p.equals("/") || p.equals("/index.html")) return asset("index.html");
            String name = p.substring(1);
            if (!name.isEmpty() && !name.contains("..") && !name.equals("yt-dlp")) return asset(name);
        } catch (Exception e) {

        }
        return missing();
    }

    private WebResourceResponse asset(String name) throws java.io.IOException {
        InputStream in = getAssets().open(name);
        String type = "application/octet-stream";
        if (name.endsWith(".html")) type = "text/html";
        else if (name.endsWith(".woff")) type = "font/woff";
        else if (name.endsWith(".svg")) type = "image/svg+xml";
        Map<String, String> head = new HashMap<String, String>();
        head.put("Cache-Control", name.endsWith(".html") ? "no-store" : "max-age=604800");
        return new WebResourceResponse(type, type.startsWith("text/") ? "UTF-8" : null, 200, "OK", head, in);
    }

    private WebResourceResponse missing() {
        Map<String, String> head = new HashMap<String, String>();
        head.put("Cache-Control", "no-store");
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", head,
                new ByteArrayInputStream(new byte[0]));
    }
}
