package com.stevejc.earshot;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** What the app's two screens share: permissions, and views built in code (no layout files). */
abstract class Screen extends Activity {

    private static final String[] PERMS = {
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
    };

    // ---- permissions ----

    /** Returns true if everything is already granted. */
    final boolean requestMissingPermissions() {
        List<String> missing = new ArrayList<>();
        for (String p : PERMS) if (!has(p)) missing.add(p);
        if (missing.isEmpty()) return true;
        requestPermissions(missing.toArray(new String[0]), 1);
        return false;
    }

    final boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    // ---- views ----

    /**
     * An empty column with a title. The theme has no action bar (Android 15 draws
     * apps edge-to-edge, and the framework bar covered the top), so the title lives here.
     */
    final LinearLayout column(String titleText) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, 0, 0, dp(12));
        col.addView(title);
        return col;
    }

    /** Makes a column scroll, clear of the status bar, navigation bar, camera cutout and keyboard. */
    final View scrolling(LinearLayout col) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        return scroll;
    }

    final Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    /** Two buttons side by side. */
    final LinearLayout row(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(12);
        r.setLayoutParams(rowLp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        r.addView(a, lp);
        r.addView(b, new LinearLayout.LayoutParams(lp));
        return r;
    }

    final TextView header(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(20), 0, dp(4));
        return t;
    }

    final int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    final void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
