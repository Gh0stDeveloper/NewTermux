package com.ghostnex.termux.app.terminal;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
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
 * draggable, resizable, minimizable and closable window. Two hosts:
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

    private final TermuxActivity mActivity;

    private FrameLayout mWindowView;
    private LinearLayout mTitleBar;
    private TextView mTitleLabel;
    private TextView mBtnMinimize;
    private TextView mBtnMaximize;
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
     */
    public void showAsOverlay() {
        if (mShowing) {
            restoreIfMinimized();
            bringToFront();
            return;
        }
        buildWindow();
        mIsOverlay = true;
        mWindowManager = (WindowManager) mActivity.getSystemService(Context.WINDOW_SERVICE);
        mOverlayParams = new WindowManager.LayoutParams(
            mInAppParams.width, mInAppParams.height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            android.graphics.PixelFormat.TRANSLUCENT);
        mOverlayParams.gravity = Gravity.TOP | Gravity.START;
        mOverlayParams.x = mSavedX;
        mOverlayParams.y = mSavedY;
        mWindowManager.addView(mWindowView, mOverlayParams);
        mShowing = true;
        focusTerminal();
    }

    /** Remove the window. The mini-term session is finished, like closing a session tab. */
    public void close() {
        if (!mShowing || mWindowView == null) return;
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

    /** Called from TermuxActivity.notifyPipUpdate() when any session's text changes. */
    public void notifySessionUpdate(TerminalSession session) {
        if (mShowing && mSession != null && mSession == session && mTerminalView != null) {
            mTerminalView.onScreenUpdated();
        }
    }

    /** Re-tint the title bar / border with the current accent color. */
    public void applyAccentColor() {
        if (mWindowView == null) return;
        int accent = NewTermuxTheme.getAccentColor(mActivity);
        GradientDrawable border = new GradientDrawable();
        border.setColor(0xFF1A1A1A);
        border.setStroke(dp(1), accent);
        border.setCornerRadius(dp(12));
        mWindowView.setBackground(border);
        if (mTitleLabel != null) mTitleLabel.setTextColor(accent);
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
        mTitleBar = new LinearLayout(mActivity);
        mTitleBar.setOrientation(LinearLayout.HORIZONTAL);
        mTitleBar.setGravity(Gravity.CENTER_VERTICAL);
        mTitleBar.setBackgroundColor(0xFF242424);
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
        mTerminalView.setTerminalViewClient(new FloatingTerminalViewClient());
        mTerminalView.setTextSize(mFontSize);
        mTerminalView.setKeepScreenOn(mActivity.getPreferences().shouldKeepScreenOn());
        body.addView(mTerminalView);

        TextView grip = new TextView(mActivity);
        grip.setText("◢");
        grip.setTextSize(14f);
        grip.setTextColor(0xFF888888);
        grip.setGravity(Gravity.BOTTOM | Gravity.END);
        FrameLayout.LayoutParams gripLp = new FrameLayout.LayoutParams(
            dp(RESIZE_GRIP_DP), dp(RESIZE_GRIP_DP));
        gripLp.gravity = Gravity.BOTTOM | Gravity.END;
        grip.setLayoutParams(gripLp);
        grip.setOnTouchListener(new ResizeTouchListener());
        body.addView(grip);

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
        mTerminalView.requestFocus();
        // Overlay windows are FLAG_NOT_FOCUSABLE until tapped: tapping the terminal
        // (onSingleTapUp) shows the keyboard. In-app, request it right away.
        if (!mIsOverlay) {
            mTerminalView.postDelayed(
                () -> KeyboardUtils.showSoftKeyboard(mActivity, mTerminalView), 300);
        }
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
        mMinimized = !mMinimized;
        mBodyContainer.setVisibility(mMinimized ? View.GONE : View.VISIBLE);
        mBtnMinimize.setText(mMinimized ? "+" : "—");
        applySizeToHost();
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

    private void applySizeToHost() {
        if (mIsOverlay) {
            try {
                mWindowManager.updateViewLayout(mWindowView, mOverlayParams);
            } catch (Exception ignored) {
            }
        } else {
            mWindowView.setLayoutParams(mInAppParams);
        }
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
                // Overlay windows are FLAG_NOT_FOCUSABLE: make this one focusable on tap
                // so the keyboard can target it.
                if (mIsOverlay) {
                    mOverlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                    try {
                        mWindowManager.updateViewLayout(mWindowView, mOverlayParams);
                    } catch (Exception ignored) {
                    }
                }
                KeyboardUtils.showSoftKeyboard(mActivity, mTerminalView);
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
