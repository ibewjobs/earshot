package com.stevejc.earshot;

import android.content.ContextWrapper;
import android.content.SharedPreferences;

import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Runs the app's real Uploader.upload() against a running receiver.py, using a
 * fake Context that supplies settings. Compiled against the Android stand-ins.
 * Args: <base url> <token> <ogg file>. Run it with tools/upload-test/run.sh.
 */
public class UploadTest {
    static int failures = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] a) throws Exception {
        String base = a[0], token = a[1];
        File src = new File(a[2]);
        File dir = Files.createTempDirectory("up").toFile();

        File good = new File(dir, "pendant_20261129T160000Z.ogg");
        Files.copy(src.toPath(), good.toPath());
        Uploader up = new Uploader(new FakeContext(base + "/", token), new ChunkStore(dir), new Prefs(new FakeContext(base + "/", token)));
        check(up.upload(good) == null && !good.exists(), "upload succeeds and phone copy is deleted");

        File again = new File(dir, "pendant_20261129T160000Z.ogg");
        Files.copy(src.toPath(), again.toPath());
        check(up.upload(again) == null && !again.exists(), "re-upload of the same file is accepted (idempotent)");

        File bad = new File(dir, "pendant_20261129T160100Z.ogg");
        Files.copy(src.toPath(), bad.toPath());
        Uploader wrongToken = new Uploader(new FakeContext(base, "x".repeat(64)), new ChunkStore(dir), new Prefs(new FakeContext(base, "x".repeat(64))));
        String err = wrongToken.upload(bad);
        check("server rejected the token".equals(err) && bad.exists(), "wrong token refused, file kept: " + err);

        File badName = new File(dir, "notes.txt");
        Files.write(badName.toPath(), new byte[]{1, 2, 3});
        String e2 = up.upload(badName);
        check(e2 != null && e2.startsWith("HTTP 400") && badName.exists(), "bad filename refused, file kept: " + e2);

        check(Uploader.testServer(base, token).ok, "health check with token");
        Uploader.ServerTest no = Uploader.testServer(base, "nope");
        check(!no.ok && no.message.contains("doesn't accept that token"), "health check rejects bad token");
        check(!Uploader.testServer("http://127.0.0.1:1", token).ok, "health check when nothing answers");
        check(!Uploader.testServer("not an address", token).ok, "health check with a broken address");
        com.sun.net.httpserver.HttpServer page = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        page.createContext("/", x -> { byte[] b = "<html>Welcome to Hotel Wi-Fi, ok</html>".getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
        page.start();
        check(!Uploader.testServer("http://127.0.0.1:" + page.getAddress().getPort(), token).ok, "a sign-in page isn't taken for the server");
        page.stop(0);

        FakeContext ctx = new FakeContext("https://old.example.com", "oldtoken");
        Prefs prefs = new Prefs(ctx);
        check(!prefs.setServer("", "t") && !prefs.setServer("https://a.example.com", " ") && prefs.serverUrl().equals("https://old.example.com"), "blank settings are never saved");
        check(prefs.setServer(" https://new.example.com ", "t2") && prefs.serverUrl().equals("https://new.example.com") && prefs.token().equals("t2"), "good settings are saved");

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    static final class FakeContext extends ContextWrapper {
        final Map<String, Object> values = new HashMap<>();

        FakeContext(String url, String token) {
            values.put("server_url", url);
            values.put("token", token);
        }

        @Override public android.content.Context getApplicationContext() { return this; }

        @Override public SharedPreferences getSharedPreferences(String n, int m) {
            return new SharedPreferences() {
                public String getString(String k, String d) { return (String) values.getOrDefault(k, d); }
                public boolean getBoolean(String k, boolean d) { return (Boolean) values.getOrDefault(k, d); }
                public int getInt(String k, int d) { return (Integer) values.getOrDefault(k, d); }
                public Editor edit() {
                    return new Editor() {
                        public Editor putString(String k, String v) { values.put(k, v); return this; }
                        public Editor putBoolean(String k, boolean v) { values.put(k, v); return this; }
                        public Editor putInt(String k, int v) { values.put(k, v); return this; }
                        public void apply() {}
                        public boolean commit() { return true; }
                    };
                }
            };
        }
    }
}
