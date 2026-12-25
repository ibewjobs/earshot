package com.stevejc.earshot;

import java.net.URI;
import java.net.URISyntaxException;

/** Tidies what was typed as the server address and token, and says what's wrong with it. No Android in here. */
public final class ServerAddress {

    private ServerAddress() {}

    /** Returns a usable https address, or throws with a message fit to show. */
    public static String clean(String typed) {
        String s = typed == null ? "" : typed.trim();
        if (s.isEmpty()) throw new IllegalArgumentException("Enter the server address first.");
        if (!s.contains("://")) s = "https://" + s;
        s = s.replaceAll("/+$", "").replaceAll("/(health|upload)$", "").replaceAll("/+$", "");
        URI u;
        try {
            u = new URI(s);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("That address isn't valid. It should look like https://stt.example.com");
        }
        if ("http".equalsIgnoreCase(u.getScheme())) {
            throw new IllegalArgumentException("The address must start with https://, so the token and audio are encrypted.");
        }
        if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) {
            throw new IllegalArgumentException("That address isn't valid. It should look like https://stt.example.com");
        }
        return s;
    }

    /** A pasted token without the spaces or line breaks that can come along with it. */
    public static String cleanToken(String typed) {
        String t = typed == null ? "" : typed.replaceAll("\\s+", "");
        if (t.isEmpty()) throw new IllegalArgumentException("Enter the upload token first.");
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) < 0x21 || t.charAt(i) > 0x7e) {
                throw new IllegalArgumentException("The token has a character in it that doesn't belong. Paste it again.");
            }
        }
        return t;
    }
}
