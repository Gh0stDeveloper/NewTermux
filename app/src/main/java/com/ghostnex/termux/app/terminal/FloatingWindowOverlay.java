package com.ghostnex.termux.app.terminal;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import com.ghostnex.features.NewTermuxSettings;
import com.ghostnex.termux.app.TermuxActivity;

/**
 * System-overlay mode for the floating mini-terminal (GhostNex v2 design).
 *
 * The overlay needs the "Draw over other apps" permission
 * (SYSTEM_ALERT_WINDOW, already declared in the Manifest). This helper owns
 * the guided flow: explain why the permission is needed, send the user to
 * the system settings screen, and fall back to the in-app window while the
 * permission is missing.
 *
 * Decision used by the speed-dial "Floating window" action
 * (see {@link TermuxActivity#openFloatingWindow()}):
 * <ul>
 *   <li>Overlay enabled in Settings and permission granted → overlay window.</li>
 *   <li>Overlay enabled but permission missing → explain + open settings,
 *       open the in-app window meanwhile.</li>
 *   <li>Otherwise → in-app window (no permission needed).</li>
 * </ul>
 */
public final class FloatingWindowOverlay {

    private FloatingWindowOverlay() {
    }

    /** Whether the system currently allows this app to draw over other apps. */
    public static boolean canDrawOverlays(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        return Settings.canDrawOverlays(context);
    }

    /**
     * Guided permission flow: explains what the permission is for and opens
     * the system "Draw over other apps" screen for this app. When the user
     * comes back with the permission granted, the overlay can be opened from
     * the speed-dial; nothing is opened automatically here.
     */
    public static void requestOverlayPermission(TermuxActivity activity) {
        new AlertDialog.Builder(activity)
            .setTitle("Floating window over other apps")
            .setMessage("To keep the mini-terminal visible while you use other apps, " +
                "allow GhostNex Termux to \"Draw over other apps\".\n\n" +
                "On the next screen, turn the permission on and come back — " +
                "the floating window will open from the + menu.\n\n" +
                "Without it, the floating window only works inside GhostNex Termux.")
            .setPositiveButton("Open settings", (dialog, which) -> {
                try {
                    Intent intent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName()));
                    activity.startActivity(intent);
                } catch (Exception e) {
                    activity.showToast("Could not open overlay settings", true);
                }
            })
            .setNegativeButton("Use in-app window", (dialog, which) ->
                activity.openFloatingWindowInApp())
            .setNeutralButton("Cancel", null)
            .show();
    }

    /**
     * Opens the floating window in the mode the user configured. Returns true
     * if a window was opened (in-app or overlay), false if the permission
     * dialog was shown instead (the in-app window opens from that dialog).
     */
    public static boolean openFloatingWindow(TermuxActivity activity) {
        if (NewTermuxSettings.isFloatingWindowOverlayEnabled(activity)) {
            if (canDrawOverlays(activity)) {
                activity.openFloatingWindowAsOverlay();
                return true;
            }
            requestOverlayPermission(activity);
            return false;
        }
        activity.openFloatingWindowInApp();
        return true;
    }
}
