package com.termux.shared.interact;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.view.ContextThemeWrapper;

import androidx.annotation.NonNull;
import androidx.annotation.StyleRes;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Builds GhostNex dialogs (Material You 3, violet by default, 28dp corners)
 * in the user's chosen accent color.
 *
 * <p>Why this helper exists: Android XML themes are static, so the dialog
 * theme ({@code GhostNexDialogTheme}) cannot re-read the accent the user
 * picked in Settings. The accent lives only in SharedPreferences
 * ({@code "newtermux_theme" / "accent_color"}, written by
 * {@code com.ghostnex.features.NewTermuxTheme} — that class is the canonical
 * definition of the prefs name, key and palette; the constants below mirror
 * it because this library module cannot depend on the app module).
 *
 * <p>How the accent is applied: one static dialog-theme overlay exists per
 * preset accent color ({@code GhostNexDialogTheme_<Name>}, children of
 * {@code GhostNexDialogTheme} in the app module). This helper picks the
 * overlay matching the stored accent and passes it to the dialog builder,
 * so the theme resolves the accent at dialog-construction time. A custom
 * (non-preset) color picked with the color picker has no static overlay, so
 * those dialogs fall back to the default violet theme and the buttons are
 * tinted with the exact custom color right after the dialog is shown
 * (see {@link #tintButtons(AlertDialog, Context)}).
 *
 * <p>Crash safety (ghostnex-6): every overlay is a child of
 * {@code GhostNexDialogTheme}, whose parent is the MaterialComponents (M2)
 * overlay {@code ThemeOverlay.MaterialComponents.MaterialAlertDialog}, and
 * the overlays only set M2/platform attributes with literal colors
 * (colorPrimary, colorSecondary, colorOnPrimary, colorOnSecondary,
 * android:colorAccent, colorControlActivated). They never reference a
 * Material3-only attribute such as {@code ?attr/colorSurfaceContainerHigh},
 * which is what crashed MaterialAlertDialogBuilder on first run (see
 * material-components issue #3981). Any future overlay must keep that rule.
 */
public final class GhostNexDialogs {

    private GhostNexDialogs() {}

    /** SharedPreferences file the accent color is stored in (see NewTermuxTheme). */
    private static final String PREFS_NAME = "newtermux_theme";
    /** SharedPreferences key for the accent color (see NewTermuxTheme). */
    private static final String KEY_ACCENT_COLOR = "accent_color";
    /** Default accent: violet, same as {@code NewTermuxTheme.DEFAULT_COLOR}. */
    public static final int DEFAULT_ACCENT = 0xFFBB86FC;

    /** The 16 preset accents (same order/values as NewTermuxTheme.COLORS). */
    public static final int[] PRESET_ACCENTS = {
        0xFFBB86FC, // Violet (default)
        0xFF2196F3, // Blue
        0xFF4CAF50, // Green
        0xFFFF9800, // Orange
        0xFFF44336, // Red
        0xFF00BCD4, // Teal
        0xFFE91E63, // Pink
        0xFFFFC107, // Gold
        0xFFFFFFFF, // White
        0xFF7986CB, // Indigo
        0xFF4DD0E1, // Cyan
        0xFF9CCC65, // Lime
        0xFFFFB300, // Amber
        0xFFA1887F, // Brown
        0xFF9E9E9E, // Graphite
        0xFF7E57C2, // Deep Violet
    };

    /** Overlay style names, in the same order as {@link #PRESET_ACCENTS}. */
    private static final String[] PRESET_THEME_NAMES = {
        "GhostNexDialogTheme_Violet",
        "GhostNexDialogTheme_Blue",
        "GhostNexDialogTheme_Green",
        "GhostNexDialogTheme_Orange",
        "GhostNexDialogTheme_Red",
        "GhostNexDialogTheme_Teal",
        "GhostNexDialogTheme_Pink",
        "GhostNexDialogTheme_Gold",
        "GhostNexDialogTheme_White",
        "GhostNexDialogTheme_Indigo",
        "GhostNexDialogTheme_Cyan",
        "GhostNexDialogTheme_Lime",
        "GhostNexDialogTheme_Amber",
        "GhostNexDialogTheme_Brown",
        "GhostNexDialogTheme_Graphite",
        "GhostNexDialogTheme_DeepViolet",
    };

    /** The user's chosen accent color, or {@link #DEFAULT_ACCENT} (violet). */
    public static int getAccentColor(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_ACCENT_COLOR, DEFAULT_ACCENT);
    }

    /** Returns true if the stored accent is a custom color with no static overlay. */
    public static boolean isCustomAccent(@NonNull Context context) {
        return getDialogThemeRes(context) == 0 && getAccentColor(context) != DEFAULT_ACCENT;
    }

    /**
     * The dialog-theme overlay for the stored accent, or 0 when the accent
     * is a custom color (no static overlay exists) or the overlay cannot be
     * found. 0 is safe to pass to the builders below: it makes them resolve
     * the activity theme's {@code materialAlertDialogTheme}/{@code
     * alertDialogTheme}, i.e. the default violet {@code GhostNexDialogTheme}.
     */
    @StyleRes
    public static int getDialogThemeRes(@NonNull Context context) {
        int accent = getAccentColor(context);
        for (int i = 0; i < PRESET_ACCENTS.length; i++) {
            if (PRESET_ACCENTS[i] == accent) {
                // The overlays live in the app module, so they are looked up
                // by name: this library module cannot reference app resources
                // at compile time. A missing name returns 0 and the dialog
                // falls back to the default violet theme — never a crash.
                return context.getResources().getIdentifier(
                    PRESET_THEME_NAMES[i], "style", context.getPackageName());
            }
        }
        return 0;
    }

    /**
     * A context whose theme is the dialog overlay for the stored accent.
     * Inflate custom dialog views with this context (e.g. {@code
     * LayoutInflater.from(GhostNexDialogs.themedContext(context))}) so
     * {@code ?attr/colorPrimary} and friends inside the layout resolve to
     * the accent instead of the activity theme. Returns the original context
     * unchanged when there is no overlay for the accent (a custom,
     * non-preset color).
     */
    @NonNull
    public static Context themedContext(@NonNull Context context) {
        int themeRes = getDialogThemeRes(context);
        if (themeRes == 0) return context;
        return new ContextThemeWrapper(context, themeRes);
    }

    /** A {@link MaterialAlertDialogBuilder} whose theme follows the stored accent. */
    @NonNull
    public static MaterialAlertDialogBuilder materialBuilder(@NonNull Context context) {
        return new MaterialAlertDialogBuilder(context, getDialogThemeRes(context));
    }

    /** An AppCompat {@link androidx.appcompat.app.AlertDialog.Builder} whose theme follows the stored accent. */
    @NonNull
    public static androidx.appcompat.app.AlertDialog.Builder appCompatBuilder(@NonNull Context context) {
        return new androidx.appcompat.app.AlertDialog.Builder(context, getDialogThemeRes(context));
    }

    /** A framework {@link AlertDialog.Builder} whose theme follows the stored accent. */
    @NonNull
    public static AlertDialog.Builder alertBuilder(@NonNull Context context) {
        return new AlertDialog.Builder(context, getDialogThemeRes(context));
    }

    /**
     * Tints a shown dialog's buttons with the stored accent color. Only
     * needed for custom (non-preset) accents, which have no static overlay:
     * preset accents already get their color from the overlay theme. Safe to
     * call for any dialog — it is a no-op when the accent is a preset. Call
     * after {@code dialog.show()}; buttons do not exist before that.
     */
    public static void tintButtons(@NonNull AlertDialog dialog, @NonNull Context context) {
        if (!isCustomAccent(context)) return;
        int accent = getAccentColor(context);
        for (int which : new int[]{DialogInterface.BUTTON_POSITIVE,
                DialogInterface.BUTTON_NEGATIVE, DialogInterface.BUTTON_NEUTRAL}) {
            android.widget.Button button = dialog.getButton(which);
            if (button != null) button.setTextColor(accent);
        }
    }

    /**
     * Same as {@link #tintButtons(AlertDialog, Context)} for AppCompat dialogs.
     */
    public static void tintButtons(@NonNull androidx.appcompat.app.AlertDialog dialog, @NonNull Context context) {
        if (!isCustomAccent(context)) return;
        int accent = getAccentColor(context);
        for (int which : new int[]{DialogInterface.BUTTON_POSITIVE,
                DialogInterface.BUTTON_NEGATIVE, DialogInterface.BUTTON_NEUTRAL}) {
            android.widget.Button button = dialog.getButton(which);
            if (button != null) button.setTextColor(accent);
        }
    }
}
