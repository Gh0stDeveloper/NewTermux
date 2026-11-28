package com.ghostnex.termux.app;

import android.app.Activity;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.ghostnex.features.NewTermuxTheme;
import com.ghostnex.termux.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.termux.shared.interact.GhostNexDialogs;

/**
 * Material You 3 replacement for the deprecated {@code android.app.ProgressDialog}
 * used while the bootstrap is downloaded and installed on first run.
 *
 * Same API surface as the old {@code ProgressDialog} usage in
 * {@link TermuxInstaller}: a message, determinate/indeterminate progress with a
 * max, and show/dismiss. The dialog is never cancelable and cannot be dismissed
 * by touching outside it, exactly like the old one.
 *
 * Every method is safe to call from any thread: calls made off the UI thread
 * are posted to it, and calls made before {@link #show()} are remembered and
 * applied when the dialog is created.
 */
public class GhostNexBootstrapProgressDialog {

    private final Activity mActivity;

    private AlertDialog mDialog;
    private LinearProgressIndicator mProgressIndicator;
    private TextView mMessageView;

    private CharSequence mMessage;
    private boolean mIndeterminate;
    private int mMax = 100;
    private int mProgress;
    private boolean mShown;

    public GhostNexBootstrapProgressDialog(Activity activity) {
        mActivity = activity;
    }

    private void runOnUiThread(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            mActivity.runOnUiThread(runnable);
        }
    }

    public void setMessage(CharSequence message) {
        mMessage = message;
        runOnUiThread(() -> {
            if (mMessageView != null) mMessageView.setText(message);
        });
    }

    public void setIndeterminate(boolean indeterminate) {
        mIndeterminate = indeterminate;
        runOnUiThread(() -> {
            if (mProgressIndicator != null) mProgressIndicator.setIndeterminate(indeterminate);
        });
    }

    public void setMax(int max) {
        mMax = max;
        runOnUiThread(() -> {
            if (mProgressIndicator != null) mProgressIndicator.setMax(max);
        });
    }

    public void setProgress(int progress) {
        mProgress = progress;
        runOnUiThread(() -> {
            if (mProgressIndicator != null) mProgressIndicator.setProgress(progress);
        });
    }

    /**
     * Kept for API compatibility with the old {@code ProgressDialog} usage.
     * The bootstrap dialog is never cancelable: dismissing it mid-install
     * would leave a partial $PREFIX behind, so the value is ignored.
     */
    public void setCancelable(boolean cancelable) {
        // Intentionally ignored; see above.
    }

    public void show() {
        runOnUiThread(() -> {
            if (mShown) return;
            mShown = true;
            // Build through GhostNexDialogs so the dialog (buttons, title,
            // progress indicator) follows the user's accent color, and
            // inflate the content with the dialog's themed context so the
            // ?attr/colorPrimary in the layout resolves to that accent.
            MaterialAlertDialogBuilder builder = GhostNexDialogs.materialBuilder(mActivity);
            View view = LayoutInflater.from(GhostNexDialogs.themedContext(mActivity))
                .inflate(R.layout.dialog_bootstrap_progress, null);
            mMessageView = view.findViewById(R.id.bootstrap_progress_message);
            mProgressIndicator = view.findViewById(R.id.bootstrap_progress_indicator);
            if (mMessage != null) mMessageView.setText(mMessage);
            mProgressIndicator.setMax(mMax);
            mProgressIndicator.setIndeterminate(mIndeterminate);
            mProgressIndicator.setProgress(mProgress);
            // The layout's ?attr/colorPrimary already resolves to the accent
            // for preset colors; set it explicitly too so a custom (non-preset)
            // accent colors the bar as well.
            mProgressIndicator.setIndicatorColor(NewTermuxTheme.getAccentColor(mActivity));
            mDialog = builder
                .setView(view)
                .setCancelable(false)
                .create();
            mDialog.setCanceledOnTouchOutside(false);
            mDialog.show();
        });
    }

    public void dismiss() {
        runOnUiThread(() -> {
            if (mDialog != null) {
                try {
                    mDialog.dismiss();
                } catch (RuntimeException ignored) {
                    // Activity already dismissed - ignore.
                }
                mDialog = null;
                mShown = false;
            }
        });
    }

}
