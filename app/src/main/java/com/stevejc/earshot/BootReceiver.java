package com.stevejc.earshot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Restarts recording after a reboot or an app update, if it was on. Starts in
 * pendant-only mode (Android forbids the microphone at boot) and the service
 * posts a "tap to turn on the phone mic" notification.
 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        if (!new Prefs(context).enabled()) return;
        try {
            RecorderService.start(context, RecorderService.ACTION_BOOT);
        } catch (RuntimeException e) {
            Log.e("Earshot", "could not start after " + a, e);
        }
    }
}
