package com.stevejc.earshot;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings, kept in SharedPreferences (private to the app). */
public final class Prefs {

    private final SharedPreferences p;

    public Prefs(Context c) {
        p = c.getSharedPreferences("earshot", Context.MODE_PRIVATE);
    }

    public String serverUrl() { return p.getString("server_url", ""); }
    public String token() { return p.getString("token", ""); }
    public String pendantAddress() { return p.getString("pendant_address", ""); }
    public String pendantName() { return p.getString("pendant_name", ""); }
    public boolean wifiOnly() { return p.getBoolean("wifi_only", false); }
    public boolean micFallback() { return p.getBoolean("mic_fallback", true); }
    public boolean wake() { return p.getBoolean("wake", false); }
    /** True while the person wants recording on; survives reboots. */
    public boolean enabled() { return p.getBoolean("enabled", false); }
    public int chunkMinutes() { return p.getInt("chunk_minutes", 5); }

    public boolean serverSet() { return !serverUrl().isEmpty() && !token().isEmpty(); }

    /** Never stores blanks. Waits for the write, and returns whether it worked. */
    public boolean setServer(String url, String token) {
        if (url.trim().isEmpty() || token.trim().isEmpty()) return false;
        return p.edit().putString("server_url", url.trim()).putString("token", token.trim()).commit();
    }

    public void setPendant(String address, String name) {
        p.edit().putString("pendant_address", address).putString("pendant_name", name).apply();
    }

    public void setWifiOnly(boolean v) { p.edit().putBoolean("wifi_only", v).apply(); }
    public void setMicFallback(boolean v) { p.edit().putBoolean("mic_fallback", v).apply(); }
    public void setWake(boolean v) { p.edit().putBoolean("wake", v).apply(); }
    public void setEnabled(boolean v) { p.edit().putBoolean("enabled", v).apply(); }
}
