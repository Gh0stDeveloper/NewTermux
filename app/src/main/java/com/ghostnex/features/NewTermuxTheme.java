package com.ghostnex.features;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Manages the user-chosen accent color for GhostNex Termux UI elements.
 */
public class NewTermuxTheme {

    private static final String PREFS_NAME = "newtermux_theme";
    private static final String KEY_ACCENT_COLOR = "accent_color";
    public static final int DEFAULT_COLOR = 0xFFBB86FC; // Purple

    public static final int[] COLORS = {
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

    public static final String[] COLOR_NAMES = {
        "Violet", "Blue", "Green", "Orange", "Red", "Teal", "Pink", "Gold", "White",
        "Indigo", "Cyan", "Lime", "Amber", "Brown", "Graphite", "Deep Violet"
    };

    public static int getAccentColor(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_ACCENT_COLOR, DEFAULT_COLOR);
    }

    public static void setAccentColor(Context context, int color) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_ACCENT_COLOR, color).apply();
    }

    public static String getColorName(int color) {
        for (int i = 0; i < COLORS.length; i++) {
            if (COLORS[i] == color) return COLOR_NAMES[i];
        }
        return String.format("#%06X", color & 0xFFFFFF);
    }

    /** Returns true if the current accent_color doesn't match any of the 16 presets. */
    public static boolean isCustomAccentActive(Context context) {
        int cur = getAccentColor(context);
        for (int c : COLORS) if (c == cur) return false;
        return true;
    }
}
