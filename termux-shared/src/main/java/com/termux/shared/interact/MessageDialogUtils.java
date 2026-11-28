package com.termux.shared.interact;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.termux.shared.R;

public class MessageDialogUtils {

    /**
     * Show a message in a dialog
     *
     * @param context The {@link Context} to use to start the dialog. An {@link Activity} {@link Context}
     *                must be passed, otherwise exceptions will be thrown.
     * @param titleText The title text of the dialog.
     * @param messageText The message text of the dialog.
     * @param onDismiss The {@link DialogInterface.OnDismissListener} to run when dialog is dismissed.
     */
    public static void showMessage(Context context, String titleText, String messageText, final DialogInterface.OnDismissListener onDismiss) {
        showMessage(context, titleText, messageText, null, null, null, null, onDismiss);
    }

    /**
     * Show a message in a dialog
     *
     * @param context The {@link Context} to use to start the dialog. An {@link Activity} {@link Context}
     *                must be passed, otherwise exceptions will be thrown.
     * @param titleText The title text of the dialog.
     * @param messageText The message text of the dialog.
     * @param positiveText The positive button text of the dialog.
     * @param onPositiveButton The {@link DialogInterface.OnClickListener} to run when positive button
     *                         is pressed.
     * @param negativeText The negative button text of the dialog. If this is {@code null}, then
     *                         negative button will not be shown.
     * @param onNegativeButton The {@link DialogInterface.OnClickListener} to run when negative button
     *                         is pressed.
     * @param onDismiss The {@link DialogInterface.OnDismissListener} to run when dialog is dismissed.
     */
    public static void showMessage(Context context, String titleText, String messageText,
                                   String positiveText,
                                   final DialogInterface.OnClickListener onPositiveButton,
                                   String negativeText,
                                   final DialogInterface.OnClickListener onNegativeButton,
                                   final DialogInterface.OnDismissListener onDismiss) {

        // Material You 3 dialog: built through GhostNexDialogs so the dark
        // surface, 28dp corners and button/link colors follow the user's
        // chosen accent color (violet by default); see GhostNexDialogs.
        MaterialAlertDialogBuilder builder = GhostNexDialogs.materialBuilder(context);

        // Inflate with the dialog's themed context so ?attr/colorPrimary in
        // the layout (title band) resolves to the chosen accent.
        LayoutInflater inflater = LayoutInflater.from(GhostNexDialogs.themedContext(context));
        View view = inflater.inflate(R.layout.dialog_show_message, null);
        if (view != null) {
            builder.setView(view);

            TextView titleView = view.findViewById(R.id.dialog_title);
            if (titleView != null)
                titleView.setText(titleText);

            TextView messageView = view.findViewById(R.id.dialog_message);
            if (messageView != null)
                messageView.setText(messageText);
        }

        if (positiveText == null)
            positiveText = context.getString(android.R.string.ok);
        builder.setPositiveButton(positiveText, onPositiveButton);

        if (negativeText != null)
            builder.setNegativeButton(negativeText, onNegativeButton);

        if (onDismiss != null)
            builder.setOnDismissListener(onDismiss);

        AlertDialog dialog = builder.create();

        // Resolve the message text color from the dialog theme so it stays
        // legible on the dark dialog surface (the old layout used near-black
        // text meant for a light dialog). Links use the stored accent
        // directly, so they follow it even for a custom (non-preset) color,
        // which has no static theme overlay.
        TextView messageView = view != null ? view.findViewById(R.id.dialog_message) : null;
        if (messageView != null) {
            int colorOnSurface = resolveThemeColor(dialog.getContext(), com.google.android.material.R.attr.colorOnSurface, 0xFFE1E1E1);
            messageView.setTextColor(colorOnSurface);
            messageView.setLinkTextColor(GhostNexDialogs.getAccentColor(context));
        }

        dialog.show();

        // A custom (non-preset) accent has no static overlay: tint the
        // buttons with the exact color now that they exist.
        GhostNexDialogs.tintButtons(dialog, context);
    }

    /** Resolves a color attribute from the given context's theme, or {@code fallback}. */
    private static int resolveThemeColor(Context context, int attr, int fallback) {
        TypedValue typedValue = new TypedValue();
        if (context.getTheme().resolveAttribute(attr, typedValue, true))
            return typedValue.data;
        return fallback;
    }

    public static void exitAppWithErrorMessage(Context context, String titleText, String messageText) {
        showMessage(context, titleText, messageText, dialog -> System.exit(0));
    }

}
