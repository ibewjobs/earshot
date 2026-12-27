package com.stevejc.earshot;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Sends finished chunks to the server, oldest first, on its own thread. A chunk
 * is deleted from the phone only after the server answers with the same
 * SHA-256 the phone computed, so nothing is lost to a dropped connection.
 */
public final class Uploader {

    private static final long IDLE_WAIT_MS = 60_000;
    private static final long MAX_BACKOFF_MS = 15 * 60_000;

    private final Context ctx;
    private final ChunkStore store;
    private final Prefs prefs;
    private final Object lock = new Object();
    private volatile boolean running = false;
    private Thread thread;
    private long backoff = 0;

    public Uploader(Context ctx, ChunkStore store, Prefs prefs) {
        this.ctx = ctx.getApplicationContext();
        this.store = store;
        this.prefs = prefs;
    }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "earshot-upload");
        thread.start();
    }

    public void stop() {
        running = false;
        poke();
    }

    /** Wake up now, e.g. a chunk was just published. */
    public void poke() {
        synchronized (lock) {
            backoff = Math.min(backoff, 5_000);
            lock.notifyAll();
        }
    }

    private void loop() {
        while (running) {
            refreshQueueStatus();
            long wait = IDLE_WAIT_MS;
            String why = readyReason();
            boolean wifiWait = UploadWatch.WIFI_ONLY.equals(why);
            if (why == null || wifiWait && next(true) != null) {
                boolean allOk = true;
                File f;
                // Looks again after every file, so a request to Jarvis goes next.
                while (running && (f = next(wifiWait)) != null) {
                    String err = upload(f);
                    refreshQueueStatus();
                    Status.uploadBlockedBy = err == null ? "" : err;
                    if (err != null) {
                        Status.lastUploadResult = "failed: " + err;
                        allOk = false;
                        break;
                    }
                }
                if (allOk) {
                    backoff = 0;
                } else {
                    backoff = backoff == 0 ? 15_000 : Math.min(MAX_BACKOFF_MS, backoff * 2);
                    wait = backoff;
                }
            } else if (store.pending().length > 0) {
                Status.lastUploadResult = "waiting: " + why;
                Status.uploadBlockedBy = why;
            }
            synchronized (lock) {
                if (running) {
                    try {
                        lock.wait(wait);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }
    }

    /** The next file to send. Waiting for Wi-Fi doesn't apply to requests: they're small and someone is waiting. */
    private File next(boolean requestsOnly) {
        File[] files = store.pending();
        return files.length == 0 || requestsOnly && !ChunkStore.isRequest(files[0].getName()) ? null : files[0];
    }

    /** Null when uploads can go ahead, otherwise the reason they can't. */
    private String readyReason() {
        if (!prefs.serverSet()) return UploadWatch.NOT_SET;
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        Network n = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return UploadWatch.OFFLINE;
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return "network not validated";
        if (prefs.wifiOnly() && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
            return UploadWatch.WIFI_ONLY;
        }
        return null;
    }

    /** Uploads one file. Returns null on success, otherwise a short error. */
    String upload(File f) {
        HttpURLConnection c = null;
        try {
            String sha = sha256(f);
            URL url = new URL(prefs.serverUrl().replaceAll("/+$", "") + "/upload");
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(20_000);
            c.setReadTimeout(60_000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(f.length());
            c.setRequestProperty("Authorization", "Bearer " + prefs.token());
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.setRequestProperty("X-Filename", f.getName());
            c.setRequestProperty("X-Sha256", sha);
            try (InputStream in = new FileInputStream(f); OutputStream out = c.getOutputStream()) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            int code = c.getResponseCode();
            String body = readBody(c, code);
            if (code == 401 || code == 403) return UploadWatch.BAD_TOKEN;
            if (code != 200 && code != 201) return "HTTP " + code;
            if (!body.contains(sha)) return "server checksum mismatch";
            if (!f.delete()) return "uploaded but could not delete " + f.getName();
            Status.lastUploadMillis = System.currentTimeMillis();
            Status.lastUploadResult = "ok: " + f.getName();
            if (ChunkStore.isRequest(f.getName())) Status.request = "sent at " + new java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(new java.util.Date());
            return null;
        } catch (IOException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** What a server test found, with a message fit to show. */
    public static final class ServerTest {
        public final boolean ok;
        public final String message;

        ServerTest(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    /** GET /health with the token; used by "Test and save". Runs on the caller's thread. */
    public static ServerTest testServer(String baseUrl, String token) {
        HttpURLConnection c = null;
        try {
            URL url = new URL(baseUrl.trim().replaceAll("/+$", "") + "/health");
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(15_000);
            c.setReadTimeout(15_000);
            c.setRequestProperty("Authorization", "Bearer " + token.trim());
            int code = c.getResponseCode();
            String body = readBody(c, code);
            // Any web page can answer 200 (a hotel's sign-in page, say); only the receiver answers this.
            if (code == 200 && body.contains("\"ok\": true")) return new ServerTest(true, "Connected.");
            if (code == 200) return new ServerTest(false, "Something answered at that address, but it isn't an Earshot server.");
            if (code == 401 || code == 403) return new ServerTest(false, "The server answered, but it doesn't accept that token.");
            return new ServerTest(false, "The server answered with an error (HTTP " + code + "). Is the address right?");
        } catch (IOException | RuntimeException e) {
            return new ServerTest(false, "Couldn't reach the server: " + e.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void refreshQueueStatus() {
        File[] files = store.pending();
        long bytes = 0;
        for (File f : files) bytes += f.length();
        Status.queuedFiles = files.length;
        Status.queuedBytes = bytes;
    }

    private static String readBody(HttpURLConnection c, int code) throws IOException {
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) return "";
        try (InputStream s = in) {
            byte[] b = s.readNBytes(4096);
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
