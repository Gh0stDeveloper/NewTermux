package com.ghostnex.termux.app.terminal;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ghostnex.features.NewTermuxTheme;
import com.ghostnex.features.NtPopupMenu;
import com.ghostnex.termux.R;
import com.ghostnex.termux.app.TermuxActivity;
import com.termux.shared.interact.ShareUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.view.KeyboardUtils;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.shared.termux.data.TermuxUrlUtils;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import java.util.LinkedHashSet;

/**
 * GhostNex v2 floating mini-terminal ("mini-term").
 *
 * A real, usable terminal window: it runs its own shell session (named
 * "mini-term", visible in the session list like any other session) inside a
 * draggable, resizable, minimizable and closable window. Minimizing swaps
 * the window for a draggable circular bubble (same host, overlay or
 * in-app); tapping the bubble restores the window with its saved geometry.
 * Two hosts:
 *
 * <ul>
 *   <li>In-app: the window is added to the activity's content view. Needs no
 *       permission and is the default.</li>
 *   <li>System overlay: the same window is added to the WindowManager with
 *       TYPE_APPLICATION_OVERLAY so it floats over other apps. Needs the
 *       "Draw over other apps" permission (see {@link FloatingWindowOverlay});
 *       it lives while the GhostNex Termux process is alive.</li>
 * </ul>
 *
 * <p>Why the overlay used to be decoration-only (fixed here):</p>
 * <ul>
 *   <li>It was created with FLAG_NOT_FOCUSABLE, so its TerminalView could never
 *       gain window focus and the IME ignored every showSoftInput() call. The
 *       tap handler cleared the flag only <i>after</i> TerminalView had already
 *       tried (and failed) to take focus, and the keyboard request raced the
 *       async updateViewLayout(). The overlay is now focusable from creation
 *       (FLAG_NOT_TOUCH_MODAL instead, so touches outside it still reach the
 *       app underneath), and focus + keyboard are requested after the window
 *       has focus.</li>
 *   <li>The TerminalView is built in code (new TerminalView(...)), so unlike
 *       the main terminal — which gets android:focusableInTouchMode from its
 *       layout XML — it was never focusable at all. It now sets focusable and
 *       focusableInTouchMode explicitly. This also fixes typing in the in-app
 *       window.</li>
 *   <li>TermuxActivity.onDestroy() closed the window unconditionally, so the
 *       overlay died with the activity (swipe from recents, system reclaim).
 *       The overlay now outlives the activity: it is held in a static slot
 *       and the next activity rebinds it (see {@link #rebind(TermuxActivity)}).
 *       The process itself is kept alive by TermuxService, which is already a
 *       foreground service (START_STICKY + startForeground), so no second
 *       service is needed.</li>
 *   <li>Session output never redrew while the app was in the background:
 *       TermuxTerminalSessionActivityClient.onTextChanged() returned early
 *       when the activity was not visible, and the service client ignored
 *       text changes entirely. Both clients now forward text changes to the
 *       surviving overlay.</li>
 * </ul>
 *
 * Pinch-to-zoom changes this window's own font size (the main terminal keeps
 * its own size). Input goes through {@link FloatingTerminalViewClient}, which
 * delegates most behaviour to the activity's main terminal client and only
 * overrides what is view-specific (scale, tap, long-press, volume keys).
 */
public class FloatingTerminalWindow {

    private static final String LOG_TAG = "FloatingTerminalWindow";

    private static final int MIN_WIDTH_DP = 240;
    private static final int MIN_HEIGHT_DP = 180;
    private static final int TITLE_BAR_HEIGHT_DP = 40;
    private static final int RESIZE_GRIP_DP = 28;
    private static final int BUBBLE_SIZE_DP = 56;
    private static final int BUBBLE_DRAG_THRESHOLD_DP = 8;

    /** The overlay window currently on screen, if any. Held statically so it
     * outlives the activity that opened it: TermuxActivity.onDestroy() must
     * not close the overlay, and the next activity instance rebinds this same
     * object (see {@link #rebind(TermuxActivity)}) instead of opening a
     * second window. Cleared by {@link #close()}. The views keep the
     * activity Context they were built with; rebind only swaps the live
     * references (activity, WindowManager) used for new operations. */
    private static FloatingTerminalWindow sOverlayWindow;

    /** The overlay window currently on screen, or null. */
    public static FloatingTerminalWindow getOverlayWindow() {
        return sOverlayWindow;
    }

    /** Non-final: {@link #rebind(TermuxActivity)} swaps it when a new activity adopts a surviving overlay. */
    private TermuxActivity mActivity;

    private FrameLayout mWindowView;
    private LinearLayout mTitleBar;
    private TextView mTitleLabel;
    private TextView mBtnMinimize;
    private TextView mBtnMaximize;
    private TextView mBtnClose;
    private TextView mGrip;
    private TerminalView mTerminalView;
    private View mBodyContainer;
    private TerminalSession mSession;

    private boolean mShowing;
    private boolean mIsOverlay;
    private boolean mMinimized;
    private boolean mMaximized;
    private int mSavedWidth;
    private int mSavedHeight;
    private int mSavedX;
    private int mSavedY;

    /** Bubble state (memory only, never persisted). While the window is
     * minimized to a bubble, mWindowView is detached and only the bubble is
     * on screen; the mini-term session keeps running untouched. Tap the
     * bubble to restore the window (see {@link #restoreBubble()}).
     * No close button on the bubble in v1: close with × after restoring.
     * Long-press to close is a product decision, deliberately not
     * implemented here. */
    private boolean mBubbleShowing;
    private ImageView mBubbleView;
    private WindowManager.LayoutParams mBubbleParams;
    private FrameLayout.LayoutParams mBubbleInAppParams;
    private int mBubbleX;
    private int mBubbleY;

    private WindowManager mWindowManager;
    private WindowManager.LayoutParams mOverlayParams;
    private FrameLayout.LayoutParams mInAppParams;

    /** This window's own font size (starts from the global preference). */
    private int mFontSize;

    public FloatingTerminalWindow(TermuxActivity activity) {
        mActivity = activity;
    }

    public boolean isShowing() {
        return mShowing;
    }

    /** True if this window is currently shown as a system overlay. */
    public boolean isOverlay() {
        return mShowing && mIsOverlay;
    }

    /**
     * Point this window at a new activity instance. Used when an overlay that
     * outlived its activity is adopted by the next TermuxActivity: the view
     * hierarchy and the mini-term session stay exactly as they were, only the
     * activity used for fresh lookups (preferences, service, IME) changes.
     * Also refreshes the screen, which may have gone stale while no activity
     * was bound.
     */
    public void rebind(TermuxActivity activity) {
        if (activity == null) return;
        mActivity = activity;
        if (mIsOverlay) {
            mWindowManager = (WindowManager) activity.getApplicationContext()
                .getSystemService(Context.WINDOW_SERVICE);
            if (mShowing && mBubbleShowing && mBubbleView != null && mBubbleParams != null) {
                // Minimized to bubble: refresh only the bubble's WindowManager
                // binding. Never auto-expand on rebind — the bubble stays a
                // bubble until the user taps it.
                try {
                    mWindowManager.updateViewLayout(mBubbleView, mBubbleParams);
                } catch (Exception ignored) {
                }
            } else if (mShowing && mWindowView != null && mOverlayParams != null) {
                try {
                    mWindowManager.updateViewLayout(mWindowView, mOverlayParams);
                } catch (Exception ignored) {
                }
            }
        }
        if (mTerminalView != null) mTerminalView.onScreenUpdated();
        // The new activity may carry a different accent than the one this
        // surviving overlay was built with: re-tint border, title bar,
        // buttons, grip and bubble.
        applyAccentColor();
    }

    public TerminalSession getSession() {
        return mSession;
    }

    /** Show (or bring to front) the window inside the app. No permission needed. */
    public void showInApp() {
        if (mShowing) {
            restoreIfMinimized();
            bringToFront();
            return;
        }
        buildWindow();
        mIsOverlay = false;
        ViewGroup content = mActivity.findViewById(android.R.id.content);
        content.addView(mWindowView, mInAppParams);
        mShowing = true;
        focusTerminal();
    }

    /**
     * Show the same window floating over other apps. Callers must check
     * {@link FloatingWindowOverlay#canDrawOverlays(Context)} first.
     *
     * The window is FOCUSABLE from creation (no FLAG_NOT_FOCUSABLE): that is
     * what lets the TerminalView take focus and the IME target it, i.e. what
     * makes typing possible. FLAG_NOT_TOUCH_MODAL keeps touches outside the
     * window going to the app underneath, so the user can still use the other
     * app without closing the mini-term; tapping the terminal takes focus
     * back and the keyboard returns. SOFT_INPUT_ADJUST_RESIZE shrinks the
     * window above the keyboard instead of letting the keyboard cover the
     * line being typed.
     */
    public void showAsOverlay() {
        if (mShowing) {
            restoreIfMinimized();
            bringToFront();
            return;
        }
        buildWindow();
        mIsOverlay = true;
        // Application context, not the activity: the WindowManager outlives
        // the activity, and so does this window (see rebind()).
        mWindowManager = (WindowManager) mActivity.getApplicationContext()
            .getSystemService(Context.WINDOW_SERVICE);
        mOverlayParams = new WindowManager.LayoutParams(
            mInAppParams.width, mInAppParams.height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            android.graphics.PixelFormat.TRANSLUCENT);
        mOverlayParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        mOverlayParams.gravity = Gravity.TOP | Gravity.START;
        mOverlayParams.x = mSavedX;
        mOverlayParams.y = mSavedY;
        mWindowManager.addView(mWindowView, mOverlayParams);
        sOverlayWindow = this;
        mShowing = true;
        focusTerminal();
    }

    /** Remove the window. The mini-term session is finished, like closing a session tab. */
    public void close() {
        if (!mShowing || mWindowView == null) return;
        // A minimized window is a bubble, not a window: take the bubble down
        // first (same try/catch degradation as the window itself — a revoked
        // overlay permission must not crash the close path).
        removeBubbleView();
        mBubbleShowing = false;
        try {
            if (mIsOverlay && mWindowManager != null) {
                mWindowManager.removeView(mWindowView);
            } else if (mWindowView.getParent() instanceof ViewGroup) {
                ((ViewGroup) mWindowView.getParent()).removeView(mWindowView);
            }
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to remove floating window: " + e);
        }
        mShowing = false;
        mMinimized = false;
        mMaximized = false;
        if (sOverlayWindow == this) sOverlayWindow = null;
        if (mTerminalView != null) {
            // Do not leave the IME attached to a detached view.
            try {
                KeyboardUtils.hideSoftKeyboard(mActivity, mTerminalView);
            } catch (Exception ignored) {
            }
        }
        if (mSession != null) {
            TerminalSession session = mSession;
            mSession = null;
            session.finishIfRunning();
            if (mActivity.getTermuxTerminalSessionClient() != null)
                mActivity.getTermuxTerminalSessionClient().removeFinishedSession(session);
        }
        mTerminalView = null;
        mWindowView = null;
    }

    /** Called when the mini-term session's text changes. Reached from both
     * session clients (activity client while the activity is bound, service
     * client while it is not) so the overlay keeps redrawing while the app is
     * in the background or its activity is gone. */
    public void notifySessionUpdate(TerminalSession session) {
        if (mShowing && mSession != null && mSession == session && mTerminalView != null) {
            mTerminalView.onScreenUpdated();
        }
    }

    /** Re-tint the title bar / border / buttons / grip / bubble with the current accent color.
     * Every view is null-guarded: buildWindow() calls this before the title
     * bar exists, and rebind() calls it on a surviving overlay. */
    public void applyAccentColor() {
        if (mWindowView == null) return;
        int accent = NewTermuxTheme.getAccentColor(mActivity);
        GradientDrawable border = new GradientDrawable();
        border.setColor(0xFF1A1A1A);
        border.setStroke(dp(1), accent);
        border.setCornerRadius(dp(12));
        mWindowView.setBackground(border);
        if (mTitleLabel != null) mTitleLabel.setTextColor(accent);
        // Title bar: darkened accent, so the bar reads as accented while
        // staying dark like the rest of the terminal chrome (a full-strength
        // accent background would glare next to the terminal body).
        if (mTitleBar != null) mTitleBar.setBackgroundColor(darkenAccent(accent, 0.82f));
        if (mBtnMinimize != null) mBtnMinimize.setTextColor(accent);
        if (mBtnMaximize != null) mBtnMaximize.setTextColor(accent);
        if (mBtnClose != null) mBtnClose.setTextColor(accent);
        if (mGrip != null) mGrip.setTextColor(withAlpha(accent, 0x99));
        // A minimized window keeps its bubble on screen: re-tint its border
        // too, or the bubble would keep the accent from before the change.
        if (mBubbleView != null) mBubbleView.setBackground(bubbleBackground(accent));
    }

    /** Blend the accent toward black: {@code blackFraction} 0.82 keeps 18% accent. */
    private static int darkenAccent(int accent, float blackFraction) {
        float keep = 1f - blackFraction;
        return Color.argb(0xFF,
            Math.round(Color.red(accent) * keep),
            Math.round(Color.green(accent) * keep),
            Math.round(Color.blue(accent) * keep));
    }

    /** Same color with a different alpha channel. */
    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    /** Circular bubble background: dark fill with an accent border. */
    private GradientDrawable bubbleBackground(int accent) {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(0xFF1A1A1A);
        background.setStroke(dp(2), accent);
        return background;
    }

    // ----------------------------------------------------------------------------------
    // Construction
    // ----------------------------------------------------------------------------------

    private void buildWindow() {
        float density = mActivity.getResources().getDisplayMetrics().density;
        int screenW = mActivity.getResources().getDisplayMetrics().widthPixels;
        int screenH = mActivity.getResources().getDisplayMetrics().heightPixels;
        int defaultW = Math.min((int) (screenW * 0.85f), dp(560));
        int defaultH = (int) (screenH * 0.55f);
        mSavedX = (int) (16 * density);
        mSavedY = (int) (screenH * 0.30f);
        mSavedWidth = defaultW;
        mSavedHeight = defaultH;

        mFontSize = mActivity.getPreferences().getFontSize();

        // --- Root: rounded card with accent border ---
        mWindowView = new FrameLayout(mActivity);
        mInAppParams = new FrameLayout.LayoutParams(defaultW, defaultH);
        mInAppParams.gravity = Gravity.TOP | Gravity.START;
        mInAppParams.leftMargin = mSavedX;
        mInAppParams.topMargin = mSavedY;
        applyAccentColor();

        LinearLayout column = new LinearLayout(mActivity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mWindowView.addView(column);

        // --- Title bar: drag handle + minimize / maximize / close ---
        // Background is the darkened accent, set by applyAccentColor()
        // (called again at the end of buildWindow, once these views exist).
        mTitleBar = new LinearLayout(mActivity);
        mTitleBar.setOrientation(LinearLayout.HORIZONTAL);
        mTitleBar.setGravity(Gravity.CENTER_VERTICAL);
        mTitleBar.setPadding(dp(12), 0, dp(4), 0);
        mTitleBar.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(TITLE_BAR_HEIGHT_DP)));
        column.addView(mTitleBar);

        mTitleLabel = new TextView(mActivity);
        mTitleLabel.setText("mini-term · ~/");
        mTitleLabel.setTypeface(Typeface.MONOSPACE);
        mTitleLabel.setTextSize(13f);
        mTitleLabel.setMaxLines(1);
        mTitleLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mTitleLabel.setLayoutParams(titleLp);
        mTitleBar.addView(mTitleLabel);

        mBtnMinimize = makeTitleButton("—", "Minimize");
        mBtnMinimize.setOnClickListener(v -> toggleMinimized());
        mTitleBar.addView(mBtnMinimize);

        mBtnMaximize = makeTitleButton("▢", "Maximize");
        mBtnMaximize.setOnClickListener(v -> toggleMaximized());
        mTitleBar.addView(mBtnMaximize);

        TextView btnClose = makeTitleButton("×", "Close");
        btnClose.setOnClickListener(v -> close());
        mBtnClose = btnClose;
        mTitleBar.addView(btnClose);

        mTitleBar.setOnTouchListener(new DragTouchListener());

        // --- Body: real TerminalView + resize grip ---
        FrameLayout body = new FrameLayout(mActivity);
        body.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        column.addView(body);
        mBodyContainer = body;

        mTerminalView = new TerminalView(mActivity, null);
        mTerminalView.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // The main terminal gets focusableInTouchMode from its layout XML; this
        // view is built in code, so without these two lines requestFocus()
        // silently fails and no keyboard ever appears — in either mode.
        mTerminalView.setFocusable(true);
        mTerminalView.setFocusableInTouchMode(true);
        mTerminalView.setTerminalViewClient(new FloatingTerminalViewClient());
        mTerminalView.setTextSize(mFontSize);
        mTerminalView.setKeepScreenOn(mActivity.getPreferences().shouldKeepScreenOn());
        body.addView(mTerminalView);

        TextView grip = new TextView(mActivity);
        grip.setText("◢");
        grip.setTextSize(14f);
        grip.setGravity(Gravity.BOTTOM | Gravity.END);
        FrameLayout.LayoutParams gripLp = new FrameLayout.LayoutParams(
            dp(RESIZE_GRIP_DP), dp(RESIZE_GRIP_DP));
        gripLp.gravity = Gravity.BOTTOM | Gravity.END;
        grip.setLayoutParams(gripLp);
        grip.setOnTouchListener(new ResizeTouchListener());
        mGrip = grip;
        body.addView(grip);

        // Title bar, buttons and grip now exist: tint them with the accent
        // (the applyAccentColor() call at the top of buildWindow ran before
        // they were created, so on its own it only tinted the border).
        applyAccentColor();

        attachSession();
        updateTitleWithCwd();
    }

    private TextView makeTitleButton(String glyph, String description) {
        TextView btn = new TextView(mActivity);
        btn.setText(glyph);
        btn.setTextSize(18f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(0xFFFFFFFF);
        btn.setGravity(Gravity.CENTER);
        btn.setContentDescription(description);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
        btn.setLayoutParams(lp);
        return btn;
    }

    /** Create the mini-term session (a real session, listed with the others). */
    private void attachSession() {
        if (mActivity.getTermuxService() == null) return;
        TerminalSession current = mActivity.getCurrentSession();
        String workingDirectory = current != null
            ? current.getCwd()
            : mActivity.getProperties().getDefaultWorkingDirectory();
        TermuxSession termuxSession = mActivity.getTermuxService().createTermuxSession(
            null, null, null, workingDirectory, false, "mini-term");
        if (termuxSession == null) return;
        mSession = termuxSession.getTerminalSession();
        mTerminalView.attachSession(mSession);
        // Apply the user's fonts/colors to the new session, as for any new session.
        if (mActivity.getTermuxTerminalSessionClient() != null)
            mActivity.getTermuxTerminalSessionClient().checkForFontAndColors();
        mTerminalView.setTextSize(mFontSize);
        mActivity.termuxSessionListNotifyUpdated();
    }

    private void updateTitleWithCwd() {
        if (mTitleLabel == null || mSession == null) return;
        String cwd = mSession.getCwd();
        if (cwd == null || cwd.isEmpty()) cwd = "~";
        String home = TermuxConstants.TERMUX_HOME_DIR_PATH;
        if (cwd.startsWith(home)) cwd = "~" + cwd.substring(home.length());
        mTitleLabel.setText("mini-term · " + cwd);
    }

    private void focusTerminal() {
        if (mTerminalView == null) return;
        // Same for both hosts now that the overlay is focusable: take focus,
        // then ask the IME. The post gives the window time to gain focus —
        // showSoftInput() on an unfocused view/window is silently ignored —
        // and the hasFocus() guard keeps the keyboard from popping up over
        // another app if the user already moved on.
        mTerminalView.requestFocus();
        mTerminalView.postDelayed(() -> {
            if (mTerminalView == null) return;
            mTerminalView.requestFocus();
            if (!mTerminalView.hasFocus()) return;
            KeyboardUtils.showSoftKeyboard(mActivity, mTerminalView);
        }, 300);
    }

    private void bringToFront() {
        if (mWindowView == null) return;
        mWindowView.bringToFront();
        if (mIsOverlay && mWindowManager != null && mOverlayParams != null) {
            try {
                mWindowManager.updateViewLayout(mWindowView, mOverlayParams);
            } catch (Exception ignored) {
            }
        }
        focusTerminal();
    }

    private void restoreIfMinimized() {
        if (mMinimized) toggleMinimized();
    }

    private void toggleMinimized() {
        if (mWindowView == null || mBodyContainer == null) return;
        if (!mMinimized) {
            minimizeToBubble();
        } else {
            restoreBubble();
        }
    }

    /**
     * Minimize to a draggable circular bubble. Unlike the old behaviour —
     * which only hid the body and left a full-height empty rectangle —
     * the window itself is detached and the bubble takes its place, so no
     * empty #1A1A1A rectangle stays on screen. The session is NOT finished
     * (never call close() here: it nulls mTerminalView and clears the
     * static overlay slot) and the geometry is saved for the restore.
     * Double-tap guard: mBubbleShowing is set before any view work, so a
     * second fast tap on "—" cannot attach a second bubble.
     */
    private void minimizeToBubble() {
        if (mBubbleShowing) return;
        // Save the geometry the restore needs. While maximized the saved
        // size already holds the pre-maximize size (see toggleMaximized),
        // so minimize also exits the maximized state instead of saving
        // MATCH_PARENT (-1) as the restore size.
        if (mMaximized) {
            mMaximized = false;
            if (mBtnMaximize != null) mBtnMaximize.setText("▢");
        } else {
            mSavedWidth = currentWidth();
            mSavedHeight = currentHeight();
        }
        // mSavedX/mSavedY are kept in sync by setWindowPosition().
        mMinimized = true;
        mBubbleShowing = true;
        if (mBtnMinimize != null) mBtnMinimize.setText("+");

        int size = dp(BUBBLE_SIZE_DP);
        int screenW = mActivity.getResources().getDisplayMetrics().widthPixels;
        int screenH = mActivity.getResources().getDisplayMetrics().heightPixels;
        // Start where the window was, clamped to the screen. buildWindow()
        // always saves a position, so there is no "no position yet" case to
        // fall back to the right edge / vertical middle for.
        mBubbleX = Math.max(0, Math.min(mSavedX, screenW - size));
        mBubbleY = Math.max(0, Math.min(mSavedY, screenH - size));

        mBubbleView = buildBubbleView();
        try {
            if (mIsOverlay && mWindowManager != null) {
                mWindowManager.removeView(mWindowView);
                // FLAG_NOT_FOCUSABLE *is* correct here, unlike for the
                // terminal window: the bubble must not steal focus or pop
                // the keyboard — tap only restores the window.
                mBubbleParams = new WindowManager.LayoutParams(
                    size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    android.graphics.PixelFormat.TRANSLUCENT);
                mBubbleParams.gravity = Gravity.TOP | Gravity.START;
                mBubbleParams.x = mBubbleX;
                mBubbleParams.y = mBubbleY;
                mWindowManager.addView(mBubbleView, mBubbleParams);
            } else {
                if (mWindowView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) mWindowView.getParent()).removeView(mWindowView);
                }
                mBubbleInAppParams = new FrameLayout.LayoutParams(size, size);
                mBubbleInAppParams.gravity = Gravity.TOP | Gravity.START;
                mBubbleInAppParams.leftMargin = mBubbleX;
                mBubbleInAppParams.topMargin = mBubbleY;
                ViewGroup content = mActivity.findViewById(android.R.id.content);
                content.addView(mBubbleView, mBubbleInAppParams);
            }
        } catch (Exception e) {
            // Overlay permission revoked mid-minimize (or a stale host):
            // degrade to a closed bubble instead of crashing. The window
            // itself stays detached; the session survives in the background
            // and the user can reopen it from the speed-dial.
            Logger.logError(LOG_TAG, "Failed to show bubble: " + e);
            removeBubbleView();
            mBubbleShowing = false;
        }
    }

    /**
     * Restore the window from the bubble: bubble down, window back with the
     * saved geometry (re-clamped — a rotation may have shrunk the screen),
     * body visible, "—" glyph, front + focus + redraw.
     * Called from toggleMinimized() and from restoreIfMinimized(), which is
     * what showInApp()/showAsOverlay() run first — so tapping "Floating
     * window" in the speed-dial while the bubble is visible restores the
     * window instead of creating a second one.
     */
    private void restoreBubble() {
        if (mBubbleShowing) {
            removeBubbleView();
            mBubbleShowing = false;
        }
        mMinimized = false;
        if (mBodyContainer != null) mBodyContainer.setVisibility(View.VISIBLE);
        if (mBtnMinimize != null) mBtnMinimize.setText("—");
        clampSavedPosition();
        if (mWindowView.getParent() == null) {
            // Normal path: the window was detached when the bubble went up
            // (also covers the failed-minimize case, where the bubble never
            // attached but the window was already removed — this retries the
            // re-add instead of leaving the window invisible).
            try {
                if (mIsOverlay && mWindowManager != null) {
                    mOverlayParams.width = mSavedWidth;
                    mOverlayParams.height = mSavedHeight;
                    mOverlayParams.x = mSavedX;
                    mOverlayParams.y = mSavedY;
                    mWindowManager.addView(mWindowView, mOverlayParams);
                } else {
                    mInAppParams.width = mSavedWidth;
                    mInAppParams.height = mSavedHeight;
                    mInAppParams.leftMargin = mSavedX;
                    mInAppParams.topMargin = mSavedY;
                    ViewGroup content = mActivity.findViewById(android.R.id.content);
                    content.addView(mWindowView, mInAppParams);
                }
            } catch (Exception e) {
                Logger.logError(LOG_TAG, "Failed to restore floating window: " + e);
                return;
            }
        } else {
            // Defensive: window still attached, just re-apply saved geometry.
            setWindowSize(mSavedWidth, mSavedHeight);
            setWindowPosition(mSavedX, mSavedY);
        }
        bringToFront();
        focusTerminal();
        if (mTerminalView != null) mTerminalView.onScreenUpdated();
    }

    /** Detach the bubble from whichever host holds it. Never throws. */
    private void removeBubbleView() {
        if (mBubbleView == null) return;
        try {
            if (mIsOverlay && mWindowManager != null) {
                mWindowManager.removeView(mBubbleView);
            } else if (mBubbleView.getParent() instanceof ViewGroup) {
                ((ViewGroup) mBubbleView.getParent()).removeView(mBubbleView);
            }
        } catch (Exception e) {
            // Permission revoked while the bubble was visible, or the host
            // is already gone: drop our reference and move on, no crash.
            Logger.logError(LOG_TAG, "Failed to remove bubble: " + e);
        }
        mBubbleView = null;
        mBubbleParams = null;
        mBubbleInAppParams = null;
    }

    /** Circular bubble: the app's white foreground vector on dark #1A1A1A
     * with an accent border. @drawable/ic_foreground is the app icon's own
     * vector (108×108 viewport, white), so no new asset and no PNG;
     * @drawable/ic_floating_window is the fallback if that ever goes away. */
    private ImageView buildBubbleView() {
        ImageView bubble = new ImageView(mActivity);
        int padding = dp(12);
        bubble.setImageResource(R.drawable.ic_foreground);
        bubble.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        bubble.setPadding(padding, padding, padding, padding);
        bubble.setBackground(bubbleBackground(NewTermuxTheme.getAccentColor(mActivity)));
        bubble.setContentDescription("mini-term");
        bubble.setOnTouchListener(new BubbleTouchListener());
        return bubble;
    }

    private void setBubblePosition(int x, int y) {
        mBubbleX = x;
        mBubbleY = y;
        if (mBubbleView == null) return;
        if (mIsOverlay) {
            if (mBubbleParams == null || mWindowManager == null) return;
            mBubbleParams.x = x;
            mBubbleParams.y = y;
            try {
                mWindowManager.updateViewLayout(mBubbleView, mBubbleParams);
            } catch (Exception ignored) {
            }
        } else {
            if (mBubbleInAppParams == null) return;
            mBubbleInAppParams.leftMargin = x;
            mBubbleInAppParams.topMargin = y;
            mBubbleView.setLayoutParams(mBubbleInAppParams);
        }
    }

    /** Re-clamp the saved window geometry to the current screen (rotation
     * may have shrunk it) before the restore re-adds the window. */
    private void clampSavedPosition() {
        int screenW = mActivity.getResources().getDisplayMetrics().widthPixels;
        int screenH = mActivity.getResources().getDisplayMetrics().heightPixels;
        mSavedX = Math.max(0, Math.min(mSavedX, screenW - dp(80)));
        mSavedY = Math.max(0, Math.min(mSavedY, screenH - dp(TITLE_BAR_HEIGHT_DP)));
        mSavedWidth = Math.max(dp(MIN_WIDTH_DP), Math.min(mSavedWidth, screenW));
        mSavedHeight = Math.max(dp(MIN_HEIGHT_DP), Math.min(mSavedHeight, screenH));
    }

    private void toggleMaximized() {
        if (mWindowView == null) return;
        mMaximized = !mMaximized;
        if (mMaximized) {
            mSavedWidth = currentWidth();
            mSavedHeight = currentHeight();
            setWindowSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        } else {
            setWindowSize(mSavedWidth, mSavedHeight);
        }
        mBtnMaximize.setText(mMaximized ? "❐" : "▢");
    }

    private int currentWidth() {
        return mIsOverlay ? mOverlayParams.width : mInAppParams.width;
    }

    private int currentHeight() {
        return mIsOverlay ? mOverlayParams.height : mInAppParams.height;
    }

    private void setWindowSize(int width, int height) {
        if (mIsOverlay) {
            mOverlayParams.width = width;
            mOverlayParams.height = height;
            try {
                mWindowManager.updateViewLayout(mWindowView, mOverlayParams);
            } catch (Exception ignored) {
            }
        } else {
            mInAppParams.width = width;
            mInAppParams.height = height;
            mWindowView.setLayoutParams(mInAppParams);
        }
    }

    private void setWindowPosition(int x, int y) {
        if (mIsOverlay) {
            mOverlayParams.x = x;
            mOverlayParams.y = y;
            try {
                mWindowManager.updateViewLayout(mWindowView, mOverlayParams);
            } catch (Exception ignored) {
            }
        } else {
            mInAppParams.leftMargin = x;
            mInAppParams.topMargin = y;
            mWindowView.setLayoutParams(mInAppParams);
        }
        mSavedX = x;
        mSavedY = y;
    }

    private int dp(int value) {
        return Math.round(value * mActivity.getResources().getDisplayMetrics().density);
    }

    // ----------------------------------------------------------------------------------
    // Drag (title bar) and resize (bottom-right grip)
    // ----------------------------------------------------------------------------------

    private class DragTouchListener implements View.OnTouchListener {
        private float downRawX, downRawY;
        private int downX, downY;
        private boolean dragging;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    downX = mSavedX;
                    downY = mSavedY;
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) (event.getRawX() - downRawX);
                    int dy = (int) (event.getRawY() - downRawY);
                    if (!dragging && Math.abs(dx) + Math.abs(dy) < dp(4)) return true;
                    dragging = true;
                    int screenW = mActivity.getResources().getDisplayMetrics().widthPixels;
                    int screenH = mActivity.getResources().getDisplayMetrics().heightPixels;
                    int newX = Math.max(0, Math.min(downX + dx, screenW - dp(80)));
                    int newY = Math.max(0, Math.min(downY + dy, screenH - dp(TITLE_BAR_HEIGHT_DP)));
                    setWindowPosition(newX, newY);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
                default:
                    return false;
            }
        }
    }

    /**
     * Bubble drag / tap, modelled on {@link DragTouchListener}: ACTION_DOWN
     * saves position and time; ACTION_MOVE only counts as a drag past a
     * dp(8) threshold; ACTION_UP without a drag is a tap and restores the
     * window; with a drag the final position is already saved by
     * setBubblePosition() on every move. No close gesture: v1 has no close
     * button on the bubble and long-press to close is a product decision
     * that was deliberately not implemented.
     */
    private class BubbleTouchListener implements View.OnTouchListener {
        private float downRawX, downRawY;
        private int downX, downY;
        private long downTime;
        private boolean dragging;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    downX = mBubbleX;
                    downY = mBubbleY;
                    downTime = event.getEventTime();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) (event.getRawX() - downRawX);
                    int dy = (int) (event.getRawY() - downRawY);
                    if (!dragging && Math.abs(dx) + Math.abs(dy) < dp(BUBBLE_DRAG_THRESHOLD_DP)) return true;
                    dragging = true;
                    int screenW = mActivity.getResources().getDisplayMetrics().widthPixels;
                    int screenH = mActivity.getResources().getDisplayMetrics().heightPixels;
                    int size = dp(BUBBLE_SIZE_DP);
                    int newX = Math.max(0, Math.min(downX + dx, screenW - size));
                    int newY = Math.max(0, Math.min(downY + dy, screenH - size));
                    setBubblePosition(newX, newY);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!dragging) {
                        restoreBubble();
                    }
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
                default:
                    return false;
            }
        }
    }

    private class ResizeTouchListener implements View.OnTouchListener {
        private float downRawX, downRawY;
        private int downW, downH;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    downW = currentWidth();
                    downH = currentHeight();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int newW = Math.max(dp(MIN_WIDTH_DP), downW + (int) (event.getRawX() - downRawX));
                    int newH = Math.max(dp(MIN_HEIGHT_DP), downH + (int) (event.getRawY() - downRawY));
                    setWindowSize(newW, newH);
                    return true;
                }
                default:
                    return false;
            }
        }
    }

    // ----------------------------------------------------------------------------------
    // TerminalViewClient for the floating terminal
    // ----------------------------------------------------------------------------------

    private class FloatingTerminalViewClient implements TerminalViewClient {

        private TermuxTerminalViewClient main() {
            return mActivity.getTermuxTerminalViewClient();
        }

        @Override
        public float onScale(float scale) {
            // Pinch-to-zoom: this window's own font size only.
            if (scale < 0.9f || scale > 1.1f) {
                mFontSize = Math.max(8, Math.min(40, mFontSize + (scale > 1.f ? 1 : -1)));
                if (mTerminalView != null) mTerminalView.setTextSize(mFontSize);
                return 1.0f;
            }
            return scale;
        }

        @Override
        public void onSingleTapUp(MotionEvent e) {
            if (mSession == null || mTerminalView == null) return;
            TerminalEmulator term = mSession.getEmulator();
            if (term == null) return;
            if (mActivity.getProperties().shouldOpenTerminalTranscriptURLOnClick()) {
                int[] columnAndRow = mTerminalView.getColumnAndRow(e, true);
                String wordAtTap = term.getScreen().getWordAtLocation(columnAndRow[0], columnAndRow[1]);
                LinkedHashSet<CharSequence> urlSet = TermuxUrlUtils.extractUrls(wordAtTap);
                if (!urlSet.isEmpty()) {
                    ShareUtils.openUrl(mActivity, (String) urlSet.iterator().next());
                    return;
                }
            }
            if (!term.isMouseTrackingActive() && !e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
                // TerminalView already called requestFocus() before this callback
                // and the overlay window is focusable now, so re-requesting
                // focus + keyboard here is enough (the old code cleared
                // FLAG_NOT_FOCUSABLE here, after focus had already failed).
                // Posted: the tap's focus change must settle first, or the
                // IME ignores the request.
                if (mTerminalView != null) {
                    mTerminalView.post(() -> {
                        if (mTerminalView == null) return;
                        mTerminalView.requestFocus();
                        if (!mTerminalView.hasFocus()) return;
                        KeyboardUtils.showSoftKeyboard(mActivity, mTerminalView);
                    });
                }
            }
        }

        @Override
        public boolean shouldBackButtonBeMappedToEscape() {
            return mActivity.getProperties().isBackKeyTheEscapeKey();
        }

        @Override
        public boolean shouldEnforceCharBasedInput() {
            return mActivity.getProperties().isEnforcingCharBasedInput();
        }

        @Override
        public boolean shouldUseCtrlSpaceWorkaround() {
            return mActivity.getProperties().isUsingCtrlSpaceWorkaround();
        }

        @Override
        public boolean isTerminalViewSelected() {
            return mShowing;
        }

        @Override
        public void copyModeChanged(boolean copyMode) {
            if (main() != null) main().copyModeChanged(copyMode);
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) {
            // Volume keys stay mapped to virtual Ctrl/Fn (as in the main terminal);
            // font zoom in this window is pinch-to-zoom (see onScale).
            if (keyCode == KeyEvent.KEYCODE_BACK && shouldBackButtonBeMappedToEscape()
                && mSession != null) {
                byte[] esc = {(byte) 0x1b};
                mSession.write(esc, 0, esc.length);
                return true;
            }
            return main() != null && main().onKeyDown(keyCode, e, session);
        }

        @Override
        public boolean onKeyUp(int keyCode, KeyEvent e) {
            return main() != null && main().onKeyUp(keyCode, e);
        }

        @Override
        public boolean onLongPress(MotionEvent event) {
            // URL at the long-pressed position (same behaviour as the main terminal,
            // but computed against this window's view and session).
            if (!com.ghostnex.features.NewTermuxSettings.isUrlDetectionEnabled(mActivity)) return false;
            try {
                if (mSession == null || mTerminalView == null) return false;
                int[] columnAndRow = mTerminalView.getColumnAndRow(event, true);
                String word = mSession.getEmulator().getScreen()
                    .getWordAtLocation(columnAndRow[0], columnAndRow[1]);
                if (word != null && !word.isEmpty()) {
                    LinkedHashSet<CharSequence> urlSet = TermuxUrlUtils.extractUrls(word);
                    if (!urlSet.isEmpty()) {
                        String url = (String) urlSet.iterator().next();
                        NtPopupMenu.showAtLocation(mActivity, mTerminalView,
                            (int) event.getRawX(), (int) event.getRawY(), url,
                            new String[]{"Open in browser", "Copy to clipboard"}, idx -> {
                                if (idx == 0) {
                                    ShareUtils.openUrl(mActivity, url);
                                } else {
                                    ShareUtils.copyTextToClipboard(mActivity, url,
                                        mActivity.getString(R.string.msg_select_url_copied_to_clipboard));
                                }
                            });
                        return true;
                    }
                }
            } catch (Exception ignored) {
            }
            return false;
        }

        @Override
        public boolean readControlKey() {
            return main() != null && main().readControlKey();
        }

        @Override
        public boolean readAltKey() {
            return main() != null && main().readAltKey();
        }

        @Override
        public boolean readShiftKey() {
            return main() != null && main().readShiftKey();
        }

        @Override
        public boolean readFnKey() {
            return main() != null && main().readFnKey();
        }

        @Override
        public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session) {
            return main() != null && main().onCodePoint(codePoint, ctrlDown, session);
        }

        @Override
        public void onEmulatorSet() {
            if (mTerminalView != null)
                mTerminalView.setTerminalCursorBlinkerState(true, false);
        }

        @Override
        public void logError(String tag, String message) {
            Logger.logError(tag, message);
        }

        @Override
        public void logWarn(String tag, String message) {
            Logger.logWarn(tag, message);
        }

        @Override
        public void logInfo(String tag, String message) {
            Logger.logInfo(tag, message);
        }

        @Override
        public void logDebug(String tag, String message) {
            Logger.logDebug(tag, message);
        }

        @Override
        public void logVerbose(String tag, String message) {
            Logger.logVerbose(tag, message);
        }

        @Override
        public void logStackTraceWithMessage(String tag, String message, Exception e) {
            Logger.logStackTraceWithMessage(tag, message, e);
        }

        @Override
        public void logStackTrace(String tag, Exception e) {
            Logger.logStackTrace(tag, e);
        }
    }
}
