package com.ghostnex.termux.app;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ghostnex.features.NewTermuxSettings;
import com.ghostnex.termux.app.terminal.FloatingWindowOverlay;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.logger.Logger;

/**
 * First-run permission assistant (GhostNex round 2, item 3).
 *
 * Until now storage, battery and bootstrap were each launched from a
 * different place (a background thread with code 1000, onResume(), and
 * onServiceConnected()), so on a fresh install the user could be hit by
 * several prompts at once or in a random order. This state machine runs
 * them one at a time, in order, and only advances a step once it is
 * resolved:
 *
 * <ol>
 *   <li>Storage — legacy READ+WRITE_EXTERNAL_STORAGE, code 1000, via
 *       {@link TermuxActivity#requestStoragePermission(boolean)}. Denial
 *       does NOT block: the bootstrap writes into the internal directory,
 *       storage only adds the ~/storage symlinks.</li>
 *   <li>Battery — the same exemption dialog/texts as the one-time nudge,
 *       only if keep-alive is on (default) and the exemption is still
 *       missing. Resolves when the user answers the dialog; if they chose
 *       to open the system screen, the step completes when that screen
 *       returns (code {@link #REQUEST_BATTERY_OPTIMIZATION}) or, if the
 *       device never delivers a result, when the activity resumes.</li>
 *   <li>Overlay — only if the overlay toggle is already ON (default OFF,
 *       so a normal first run skips this step). Redirects to the system
 *       screen via {@link FloatingWindowOverlay#openOverlaySettingsOrFallback}
 *       (item 4); denial or a missing settings screen falls back to the
 *       in-app window.</li>
 *   <li>Bootstrap — {@link TermuxInstaller#setupBootstrapIfNeeded} exactly
 *       as before; only when it completes is the first-run flag set and
 *       the finish callback (open the first session) run.</li>
 * </ol>
 *
 * Microphone and "install packages" are deliberately outside this flow:
 * the mic is only asked for when STT is pressed, and package installs
 * only when the updater downloads an APK.
 *
 * Each step re-checks its own condition before acting, so recreating the
 * activity (rotation while a settings screen is in front) is safe: the
 * step index is persisted in savedInstanceState and a step whose
 * condition is already satisfied is skipped. The flow never touches
 * {@code TermuxInstaller} logic and never uses ActivityResultLauncher.
 */
public final class FirstRunPermissionFlow {

    private static final String LOG_TAG = "FirstRunPermissionFlow";

    /** Request code for the battery-optimization exemption screen (step 2). */
    public static final int REQUEST_BATTERY_OPTIMIZATION = 2002;

    /** Saved-instance-state key for the current step index. */
    public static final String KEY_SAVED_STEP_INDEX = "first_run_permission_flow_step_index";

    private enum Step { STORAGE, BATTERY, OVERLAY, BOOTSTRAP }

    private static final Step[] STEPS = Step.values();

    private final TermuxActivity mActivity;
    private int mStepIndex;
    private boolean mStarted;
    private boolean mFinished;
    private boolean mStorageRequested;
    private boolean mAwaitingBatteryReturn;
    private Runnable mOnFinish;

    public FirstRunPermissionFlow(@NonNull TermuxActivity activity, int startStepIndex) {
        mActivity = activity;
        // A restored index past the end means "already finished"; restart at
        // the bootstrap step so the flag still gets set once it completes.
        mStepIndex = Math.max(0, Math.min(startStepIndex, STEPS.length - 1));
    }

    /** Sets the callback run once the whole sequence (incl. bootstrap) completes. */
    public void onFinish(@Nullable Runnable onFinish) {
        mOnFinish = onFinish;
    }

    /** True once started and before the sequence has completed. */
    public boolean isPending() {
        return mStarted && !mFinished;
    }

    public void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putInt(KEY_SAVED_STEP_INDEX, mFinished ? STEPS.length : mStepIndex);
    }

    /** Begins the sequence at the (possibly restored) current step. No-op if already started. */
    public void start() {
        if (mStarted || mFinished) return;
        mStarted = true;
        Logger.logDebug(LOG_TAG, "First-run permission flow started at step " + STEPS[mStepIndex]);
        runCurrentStep();
    }

    /**
     * Forwarded from {@link TermuxActivity#onRequestPermissionsResult}: only
     * the storage step (code 1000) belongs to this flow. The audio code
     * (201) is never consumed here.
     */
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        if (!isPending() || STEPS[mStepIndex] != Step.STORAGE) return;
        if (requestCode != PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) return;
        // Granted or denied, the step is resolved: denial does not block
        // (see class doc). The outcome toast / symlink setup is done by
        // TermuxActivity.requestStoragePermission(true).
        advance();
    }

    /**
     * Forwarded from {@link TermuxActivity#onActivityResult}: storage
     * (1000, "All files access" screen), overlay (2001) and battery (2002).
     */
    public void onActivityResult(int requestCode) {
        if (!isPending()) return;
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION && STEPS[mStepIndex] == Step.STORAGE) {
            advance();
        } else if (requestCode == PermissionUtils.REQUEST_GRANT_DISPLAY_OVER_OTHER_APPS_PERMISSION && STEPS[mStepIndex] == Step.OVERLAY) {
            advance();
        } else if (requestCode == REQUEST_BATTERY_OPTIMIZATION && STEPS[mStepIndex] == Step.BATTERY) {
            mAwaitingBatteryReturn = false;
            advance();
        }
    }

    /**
     * Forwarded from {@link TermuxActivity#onResume}: safety net for
     * settings screens that return without delivering a result (some OEM
     * builds). If we are back in the foreground, the user has left the
     * settings screen one way or another, so a step that was waiting on
     * its return is resolved instead of stalling the first run. (If the
     * legacy storage dialog is still on screen after an unlock, advancing
     * early is benign: the permission outcome still applies through the
     * normal callback, and the bootstrap simply starts behind the system
     * dialog.)
     */
    public void onResume() {
        if (!isPending()) return;
        if (STEPS[mStepIndex] == Step.STORAGE && mStorageRequested) {
            advance();
        } else if (STEPS[mStepIndex] == Step.BATTERY && mAwaitingBatteryReturn) {
            mAwaitingBatteryReturn = false;
            advance();
        }
    }

    private void runCurrentStep() {
        if (mFinished || mStepIndex >= STEPS.length) {
            finish();
            return;
        }
        switch (STEPS[mStepIndex]) {
            case STORAGE:
                runStorageStep();
                break;
            case BATTERY:
                runBatteryStep();
                break;
            case OVERLAY:
                runOverlayStep();
                break;
            case BOOTSTRAP:
                runBootstrapStep();
                break;
        }
    }

    private void advance() {
        if (mFinished) return;
        // The bootstrap step never advances: it completes via its own
        // callback in runBootstrapStep(), which also sets the done flag.
        if (STEPS[mStepIndex] == Step.BOOTSTRAP) return;
        mStepIndex++;
        if (mStepIndex >= STEPS.length) finish();
        else runCurrentStep();
    }

    private void finish() {
        if (mFinished) return;
        mFinished = true;
        Logger.logDebug(LOG_TAG, "First-run permission flow finished");
        if (mOnFinish != null) {
            Runnable onFinish = mOnFinish;
            mOnFinish = null;
            onFinish.run();
        }
    }

    private void runStorageStep() {
        if (PermissionUtils.checkAndRequestLegacyOrManageExternalStoragePermission(mActivity, -1, false)) {
            // Already granted: same as the requestStoragePermission(true)
            // path, set the symlinks up now.
            TermuxInstaller.setupStorageSymlinks(mActivity);
            advance();
            return;
        }
        mStorageRequested = true;
        mActivity.requestStoragePermission(false);
        // Resolution arrives in onRequestPermissionsResult(1000) (legacy
        // runtime permission) or onActivityResult(1000) ("All files
        // access" settings screen); onResume() is the safety net.
    }

    private void runBatteryStep() {
        if (!NewTermuxSettings.isKeepAliveInBackground(mActivity)
            || NewTermuxSettings.wasBatteryOptPrompted(mActivity)
            || PermissionUtils.checkIfBatteryOptimizationsDisabled(mActivity)) {
            advance();
            return;
        }
        mActivity.showBatteryOptimizationDialog(REQUEST_BATTERY_OPTIMIZATION, allowed -> {
            // The dialog is resolved here: never ask again.
            NewTermuxSettings.setBatteryOptPrompted(mActivity, true);
            if (!allowed) {
                advance();
            } else {
                // The exemption screen was opened: the step completes when
                // it returns (onActivityResult 2002) or, if the device
                // never delivers a result, when the activity resumes.
                mAwaitingBatteryReturn = true;
            }
        });
    }

    private void runOverlayStep() {
        if (!NewTermuxSettings.isFloatingWindowOverlayEnabled(mActivity)
            || FloatingWindowOverlay.canDrawOverlays(mActivity)) {
            advance();
            return;
        }
        // The toggle is ON but the permission is missing: redirect to the
        // system screen (item 4). If the device has no such screen, the
        // fallback (in-app window + toast) already resolved the step.
        if (!FloatingWindowOverlay.openOverlaySettingsOrFallback(mActivity)) {
            advance();
        }
        // Otherwise the result arrives in onActivityResult(2001).
    }

    private void runBootstrapStep() {
        TermuxInstaller.setupBootstrapIfNeeded(mActivity, () -> {
            NewTermuxSettings.setFirstRunPermissionsDone(mActivity, true);
            finish();
        });
    }
}
