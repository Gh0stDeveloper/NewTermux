package com.ghostnex.termux.app.terminal;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import com.ghostnex.features.NewTermuxSettings;
import com.ghostnex.termux.R;
import com.ghostnex.termux.app.TermuxActivity;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.errors.Error;
import com.termux.shared.interact.GhostNexDialogs;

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
 *
 * Round 2, item 4: the settings screen is now opened with
 * {@link #openOverlaySettingsOrFallback(Activity)} — with
 * {@code resolveActivity()} first (devices without that screen fall back
 * to the in-app window instead of crashing into a toast) and with
 * {@code startActivityForResult(..., 2001)}, so the result is handled by
 * {@link #onOverlayPermissionResult(Activity)}. The Settings toggle
 * redirects DIRECTLY, without the intermediate dialog; the speed-dial
 * keeps the explanatory dialog, but its positive button now uses the same
 * method with a result. The overlay is never opened without checking
 * {@link #canDrawOverlays(Context)} first: {@code showAsOverlay()} does
 * not check, and adding a TYPE_APPLICATION_OVERLAY view without the
 * permission is a SecurityException.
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
     * the system "Draw over other apps" screen for this app. Kept for the
     * speed-dial path; the Settings toggle redirects directly via
     * {@link #openOverlaySettingsOrFallback(Activity)} instead.
     * Accepts any Activity (it used to require a TermuxActivity, which made
     * the Settings row dead: the cast there was always null).
     */
    public static void requestOverlayPermission(Activity activity) {
        // Per-accent dialog theme via GhostNexDialogs (bug 4, ghostnex-11):
        // the old code passed the base GhostNexDialogTheme explicitly, so
        // this dialog always stayed violet even when the user had picked
        // another accent. materialBuilder() picks the
        // GhostNexDialogTheme_<Name> overlay matching the stored accent and
        // falls back to the base violet theme for a custom accent (whose
        // buttons are then tinted with the exact color below). The crash
        // safety of ghostnex-6 is kept: every overlay in that family is a
        // child of GhostNexDialogTheme, whose parent is the
        // MaterialComponents (M2) overlay with literal colors only — never
        // a Material3-only attribute.
        androidx.appcompat.app.AlertDialog permissionDialog =
            GhostNexDialogs.materialBuilder(activity)
            .setTitle(R.string.floating_window_permission_title)
            .setMessage(R.string.floating_window_permission_message)
            .setPositiveButton(R.string.floating_window_permission_open_settings, (dialog, which) -> {
                // With a result (2001): on grant the overlay opens from
                // onOverlayPermissionResult, on denial the pref reverts
                // and the in-app window is offered there.
                openOverlaySettingsOrFallback(activity);
            })
            .setNegativeButton(R.string.floating_window_permission_use_in_app, (dialog, which) -> {
                if (activity instanceof TermuxActivity)
                    ((TermuxActivity) activity).openFloatingWindowInApp();
            })
            .setNeutralButton(R.string.floating_window_permission_cancel, null)
            .show();
        // Custom (non-preset) accent has no static overlay: tint the
        // buttons with the exact color now that they exist. No-op for
        // preset accents (the overlay already colors them).
        GhostNexDialogs.tintButtons(permissionDialog, activity);
    }

    /**
     * Opens the system "Draw over other apps" screen for this app, if the
     * device has one, and reports the outcome via the caller's
     * onActivityResult({@value PermissionUtils#REQUEST_GRANT_DISPLAY_OVER_OTHER_APPS_PERMISSION}).
     *
     * @return {@code true} if the settings screen was launched (a 2001
     *         result is pending — the caller must derive it to
     *         {@link #onOverlayPermissionResult(Activity)}); {@code false}
     *         if the permission is already granted, the device has no such
     *         screen, or the launch failed. In the {@code false} cases the
     *         caller must NOT wait for a result: the fallback (in-app
     *         window + toast, overlay pref reverted to OFF) already ran.
     */
    public static boolean openOverlaySettingsOrFallback(Activity activity) {
        if (canDrawOverlays(activity)) {
            showToast(activity, "Already allowed to draw over other apps");
            return false;
        }
        Intent intent = new Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + activity.getPackageName()));
        if (intent.resolveActivity(activity.getPackageManager()) == null) {
            // Device has no overlay settings screen (some TV/embedded
            // builds): fall back to the in-app window instead of failing
            // with only a toast. Never leave the overlay toggle ON without
            // the permission.
            revertOverlayPrefAndFallback(activity);
            return false;
        }
        Error error = PermissionUtils.requestDisplayOverOtherAppsPermission(
            activity, PermissionUtils.REQUEST_GRANT_DISPLAY_OVER_OTHER_APPS_PERMISSION);
        if (error != null) {
            revertOverlayPrefAndFallback(activity);
            return false;
        }
        return true;
    }

    /**
     * Handles the onActivityResult(2001) of
     * {@link #openOverlaySettingsOrFallback(Activity)}: re-checks the
     * permission (the result code of this settings screen is not
     * reliable). If granted, opens the system overlay — only from a
     * TermuxActivity, which owns the window; from Settings the caller
     * just refreshes its switch. If denied, reverts the overlay pref to
     * OFF, toasts, and offers the in-app window instead.
     *
     * @return {@code true} if the permission is now granted.
     */
    public static boolean onOverlayPermissionResult(Activity activity) {
        if (canDrawOverlays(activity)) {
            if (activity instanceof TermuxActivity) {
                ((TermuxActivity) activity).openFloatingWindowAsOverlay();
            }
            return true;
        }
        revertOverlayPrefAndFallback(activity);
        return false;
    }

    /** Reverts the overlay toggle to OFF and falls back to the in-app window. */
    private static void revertOverlayPrefAndFallback(Activity activity) {
        NewTermuxSettings.set(activity, NewTermuxSettings.KEY_FLOATING_WINDOW_OVERLAY, false);
        showToast(activity, "Overlay permission not granted — using the in-app window");
        if (activity instanceof TermuxActivity) {
            ((TermuxActivity) activity).openFloatingWindowInApp();
        }
    }

    private static void showToast(Activity activity, String text) {
        if (activity instanceof TermuxActivity) {
            ((TermuxActivity) activity).showToast(text, false);
        } else {
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
        }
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
