package io.github.emordnilap67.downloadaudio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class DownloadService extends Service {
    static final String A_GO = "io.github.emordnilap67.downloadaudio.GO";
    static final int FG_ID = 41, DONE_ID = 42;

    static final class Job {
        int id;
        String link, folder, shown;
        boolean playlist;
        String from = "", to = "";
        String state = "waiting";
        String title = "", pct = "", note = "";
        final List<String> saved = new ArrayList<String>();
        long at = System.currentTimeMillis();
    }

    static final List<Job> jobs = new ArrayList<Job>();
    static int nextId = 1;
    static volatile Job current;
    static volatile Process proc;
    private static Thread worker;

    static int add(Context c, String link, String folder, String shown, boolean playlist) {
        return add(c, link, folder, shown, playlist, "", "");
    }

    static int add(Context c, String link, String folder, String shown, boolean playlist, String from, String to) {
        Job j = new Job();
        j.from = from == null ? "" : from.trim();
        j.to = to == null ? "" : to.trim();
        synchronized (jobs) {
            j.id = nextId++;
            j.link = link;
            j.folder = folder;
            j.shown = shown;
            j.playlist = playlist;
            jobs.add(j);
            while (jobs.size() > 30) {
                Job old = null;
                for (Job k : jobs) if (!k.state.equals("waiting") && !k.state.equals("running")) { old = k; break; }
                if (old == null) break;
                jobs.remove(old);
            }
        }
        Intent i = new Intent(c, DownloadService.class).setAction(A_GO);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
        return j.id;
    }

    static void stop(int id) {
        synchronized (jobs) {
            for (Job j : jobs) {
                if (j.id != id) continue;
                if (j.state.equals("waiting")) {
                    j.state = "stopped";
                    j.note = "Stopped before it started";
                } else if (j.state.equals("running")) {
                    j.state = "stopped";
                    j.note = "Stopped";
                    Process p = proc;
                    if (p != null) p.destroy();
                }
            }
        }
        MainActivity.changed();
    }

    static void clearDone() {
        synchronized (jobs) {
            List<Job> keep = new ArrayList<Job>();
            for (Job j : jobs) if (j.state.equals("waiting") || j.state.equals("running")) keep.add(j);
            jobs.clear();
            jobs.addAll(keep);
        }
        MainActivity.changed();
    }

    static String json() {
        JSONArray a = new JSONArray();
        try {
            synchronized (jobs) {
                for (Job j : jobs) {
                    JSONObject o = new JSONObject();
                    o.put("id", j.id);
                    o.put("link", j.link);
                    o.put("folder", j.folder);
                    o.put("shown", j.shown);
                    o.put("playlist", j.playlist);
                    o.put("state", j.state);
                    o.put("title", j.title);
                    o.put("pct", j.pct);
                    o.put("note", j.note);
                    o.put("part", j.from.isEmpty() && j.to.isEmpty() ? "" : (j.from.isEmpty() ? "0:00" : j.from) + " - " + (j.to.isEmpty() ? "the end" : j.to));
                    JSONArray s = new JSONArray();
                    for (String n : j.saved) s.put(n);
                    o.put("saved", s);
                    a.put(o);
                }
            }
        } catch (Exception ignored) {

        }
        return a.toString();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(FG_ID, progressNote("Getting ready", ""));
        synchronized (DownloadService.class) {
            if (worker == null || !worker.isAlive()) {
                worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        work();
                    }
                }, "downloads");
                worker.start();
            }
        }
        return START_NOT_STICKY;
    }

    private void work() {
        while (true) {
            Job next = null;
            synchronized (jobs) {
                for (Job j : jobs) if (j.state.equals("waiting")) { next = j; break; }
                if (next == null) {
                    current = null;
                    break;
                }
                next.state = "running";
                current = next;
            }
            MainActivity.changed();
            try {
                run(next);
            } catch (Exception e) {
                if (!next.state.equals("stopped")) {
                    next.state = "failed";
                    next.note = "Something went wrong: " + e.getMessage();
                }
            }
            proc = null;
            if (next.state.equals("running")) next.state = next.saved.isEmpty() ? "failed" : "done";
            doneNote(next);
            MainActivity.changed();
        }
        stopForeground(true);
        stopSelf();
    }

    private void run(Job j) throws Exception {
        if (Ytdl.needsSetup(this)) say(j, "Setting up the downloader (first time, about a minute)");
        Ytdl.init(this);
        say(j, "Checking for a newer downloader");
        Ytdl.maybeUpdate(this);
        if (j.state.equals("stopped")) return;

        File dest = new File(j.folder);
        if (!dest.isDirectory() && !dest.mkdirs()) {
            j.state = "failed";
            j.note = "Could not make the folder " + j.shown;
            return;
        }
        File work = new File(getCacheDir(), "dl");
        Ytdl.delete(work);
        work.mkdirs();

        String link = j.link.trim().replace("music.youtube.com", "www.youtube.com");
        List<String> a = new ArrayList<String>(Arrays.asList("--no-warnings",
                "-f", "bestaudio[ext=m4a]/bestaudio/best", "-x", "--audio-format", "mp3", "--audio-quality", "192K",
                "--embed-metadata", "--windows-filenames", "--trim-filenames", "120",
                "--extractor-retries", "10", "--retry-sleep", "extractor:exp=2:30",
                "--no-simulate",
                "--print", "before_dl:DATITLE\t%(title)s",
                "--print", "after_move:DADONE\t%(filepath)s",
                "--progress", "--newline",
                "--progress-template", "download:DAPCT %(progress._percent_str)s",
                "--progress-template", "postprocess:DAPP %(progress.postprocessor)s %(progress.status)s",
                "-o", work.getAbsolutePath() + "/%(title)s.%(ext)s"));

        if (!j.playlist && (!j.from.isEmpty() || !j.to.isEmpty())) {
            a.add("--download-sections");
            a.add("*" + (j.from.isEmpty() ? "0" : j.from) + "-" + (j.to.isEmpty() ? "inf" : j.to));
            a.add("--force-keyframes-at-cuts");
            int k = a.indexOf("-o");
            if (k >= 0) a.set(k + 1, work.getAbsolutePath() + "/%(title)s - part.%(ext)s");
        }
        if (j.playlist) {
            a.addAll(Arrays.asList("-i", "--yes-playlist", "--sleep-interval", "3", "--max-sleep-interval", "8"));
        } else {
            a.add("--no-playlist");
        }
        a.add(link);

        say(j, "Reading the link");
        Process p = proc = Ytdl.start(this, a);
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
        String line, lastErr = "";
        long shownAt = 0;
        int held = 0;
        try {
            while ((line = r.readLine()) != null) {
                if (j.state.equals("stopped")) break;
                if (line.startsWith("DATITLE\t")) {
                    j.title = line.substring(8).trim();
                    j.pct = "";
                    say(j, "");
                } else if (line.startsWith("DAPCT ")) {
                    long now = System.currentTimeMillis();
                    if (now - shownAt >= 800) {
                        shownAt = now;
                        j.pct = line.substring(6).trim();
                        say(j, "Downloading");
                    }
                } else if (line.startsWith("DAPP ") && line.contains("ExtractAudio") && line.contains("started")) {
                    j.pct = "";
                    say(j, "Making the MP3 (a long video takes a few minutes)");
                } else if (line.startsWith("DADONE\t")) {
                    File mp3 = new File(line.substring(7).trim());
                    String name = place(mp3, dest);
                    mp3.delete();
                    if (name != null) {
                        j.saved.add(name);
                        say(j, "Saved " + name);
                    } else {
                        lastErr = "Could not save it into " + j.shown;
                    }
                } else if (line.startsWith("ERROR")) {
                    lastErr = line;
                    if (held(line)) held++;
                }
            }
        } catch (java.io.IOException e) {
            if (!j.state.equals("stopped")) throw e;
        }
        if (j.state.equals("stopped")) p.destroy();
        p.waitFor();
        proc = null;
        Ytdl.delete(work);
        if (j.state.equals("stopped")) return;
        j.pct = "";
        if (j.saved.isEmpty()) {
            j.state = "failed";
            j.note = held > 0 ? "YouTube is slowing this phone down - try again in a while" : why(lastErr);
        } else {
            j.state = "done";
            j.note = j.saved.size() == 1 ? "Saved in " + j.shown : j.saved.size() + " saved in " + j.shown
                    + (lastErr.isEmpty() ? "" : " - some did not come");
        }
    }

    private String place(File mp3, File dest) {
        if (!mp3.isFile()) return null;
        String base = mp3.getName(), ext = "";
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            ext = base.substring(dot);
            base = base.substring(0, dot);
        }
        File out = new File(dest, base + ext);
        for (int n = 2; out.exists(); n++) out = new File(dest, base + " (" + n + ")" + ext);
        File part = new File(dest, "." + out.getName() + ".part");
        try {
            InputStream in = new FileInputStream(mp3);
            OutputStream o = new FileOutputStream(part);
            try {
                byte[] buf = new byte[65536];
                int k;
                while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
            } finally {
                in.close();
                o.close();
            }
            if (!part.renameTo(out)) {
                part.delete();
                return null;
            }
        } catch (Exception e) {
            part.delete();
            return null;
        }
        MediaScannerConnection.scanFile(getApplicationContext(), new String[]{out.getAbsolutePath()},
                new String[]{"audio/mpeg"}, null);
        return out.getName();
    }

    static boolean held(String line) {
        if (line.contains("confirm your age")) return false;
        return line.contains("not a bot") || line.contains("Sign in to confirm you") || line.contains("429")
                || line.contains("Too Many Requests") || line.contains("try again later") || line.contains("rate-limit")
                || line.contains("rate limit");
    }

    static String why(String err) {
        String e = err.toLowerCase(Locale.ROOT);
        if (e.isEmpty()) return "Nothing came - is it a link to something with sound?";
        if (e.contains("unsupported url")) return "That link is not one the downloader knows";
        if (e.contains("private")) return "It is private";
        if (e.contains("premium") || e.contains("members")) return "It needs a membership";
        if (e.contains("age-restricted") || e.contains("confirm your age") || e.contains("inappropriate")) return "Age-restricted";
        if (e.contains("unavailable") || e.contains("removed") || e.contains("terminated")) return "It is not there any more";
        if (e.contains("copyright")) return "Blocked for copyright";
        if (e.contains("unable to download") || e.contains("network") || e.contains("timed out")) return "Could not reach it - check the phone is online";
        String s = err.replaceFirst("^ERROR:\\s*", "").trim();
        return s.length() > 90 ? s.substring(0, 90) + "..." : s;
    }

    private void say(Job j, String what) {
        j.note = what;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(FG_ID, progressNote(j.title.isEmpty() ? "Downloading" : j.title,
                (what.isEmpty() ? "" : what) + (j.pct.isEmpty() ? "" : " " + j.pct) + " - into " + j.shown));
        MainActivity.changed();
    }

    private PendingIntent open() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private int noteIcon() {
        int id = getResources().getIdentifier("ic_note", "drawable", getPackageName());
        return id != 0 ? id : android.R.drawable.stat_sys_download_done;
    }

    private Notification progressNote(String title, String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null)
            nm.createNotificationChannel(new NotificationChannel("progress", "Download progress", NotificationManager.IMPORTANCE_LOW));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "progress") : new Notification.Builder(this);
        return b.setSmallIcon(noteIcon()).setContentTitle(title).setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open()).build();
    }

    private void doneNote(Job j) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || j.state.equals("stopped")) return;
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("done", "Downloads finished", NotificationManager.IMPORTANCE_DEFAULT));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "done") : new Notification.Builder(this);
        String title = j.state.equals("done") ? (j.saved.size() == 1 ? j.saved.get(0) : j.saved.size() + " sounds saved")
                : "Not downloaded" + (j.title.isEmpty() ? "" : ": " + j.title);
        nm.notify(DONE_ID + j.id, b.setSmallIcon(noteIcon()).setContentTitle(title).setContentText(j.note)
                .setAutoCancel(true).setContentIntent(open()).build());
    }
}
