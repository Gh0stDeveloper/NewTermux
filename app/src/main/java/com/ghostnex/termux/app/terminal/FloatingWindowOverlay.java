package com.ghostnex.termux.app.terminal;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import com.ghostnex.features.NewTermuxSettings;
import com.ghostnex.termux.R;
import com.ghostnex.termux.app.TermuxActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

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
        // Explicit GhostNexDialogTheme (M2 parent, literal backgroundTint):
        // the crash of ghostnex-6 was a Material3-only attribute
        // (?attr/colorSurfaceContainerHigh) resolved from the M2 activity
        // theme, so this dialog must never rely on a default/M3 overlay.
        new MaterialAlertDialogBuilder(activity, R.style.GhostNexDialogTheme)
            .setTitle(R.string.floating_window_permission_title)
            .setMessage(R.string.floating_window_permission_message)
            .setPositiveButton(R.string.floating_window_permission_open_settings, (dialog, which) -> {
                try {
                    Intent intent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName()));
                    activity.startActivity(intent);
                } catch (Exception e) {
                    activity.showToast("Could not open overlay settings", true);
                }
            })
            .setNegativeButton(R.string.floating_window_permission_use_in_app, (dialog, which) ->
                activity.openFloatingWindowInApp())
            .setNeutralButton(R.string.floating_window_permission_cancel, null)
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
