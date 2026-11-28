package com.ghostnex.termux.app.terminal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import com.ghostnex.features.NewTermuxTheme;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TextStyle;
import com.termux.view.TerminalRenderer;

/**
 * A tiny live-preview pip of a TerminalSession. Scales the full terminal screen down to fit
 * its view bounds using Canvas.scale(), preserving all colors and cursor state.
 * Call notifyUpdate() from onTextChanged() to keep it live.
 */
public class MiniTerminalPipView extends View {

    private TerminalSession mSession;
    private final TerminalRenderer mRenderer;
    private final Paint mBorderPaint = new Paint();
    private final Paint mBgPaint = new Paint();
    private boolean mIsActive = false;

    // Border colors. The active border is NOT a constant: it reads the
    // user's chosen accent (NewTermuxTheme) at draw time, so the selected
    // session tab follows the accent in every host of this view (toolbar
    // pip row, session list, dual-screen deck) with no caller changes.
    // Hardcoding it violet (0xFFBB86FC, the old value) left a violet border
    // on screen when any other accent was picked (bug 4, ghostnex-11).
    private static final int COLOR_BORDER_INACTIVE = 0xFF444444;
    private static final float BORDER_WIDTH = 2.5f;

    public MiniTerminalPipView(Context context) {
        super(context);
        // Font size just needs to give reasonable glyph proportions before scaling.
        mRenderer = new TerminalRenderer(12, Typeface.MONOSPACE);
        mBorderPaint.setStyle(Paint.Style.STROKE);
        mBorderPaint.setStrokeWidth(BORDER_WIDTH);
        mBorderPaint.setAntiAlias(false);
        mBgPaint.setStyle(Paint.Style.FILL);
    }

    public void setSession(TerminalSession session) {
        mSession = session;
        invalidate();
    }

    public TerminalSession getSession() {
        return mSession;
    }

    public void setActive(boolean active) {
        if (mIsActive == active) return;
        mIsActive = active;
        invalidate();
    }

    /** Call from onTextChanged() — safe from any thread. */
    public void notifyUpdate() {
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        TerminalEmulator emulator = (mSession != null) ? mSession.getEmulator() : null;

        if (emulator == null) {
            // Draw placeholder
            mBgPaint.setColor(0xFF1A1A1A);
            canvas.drawRect(0, 0, getWidth(), getHeight(), mBgPaint);
        } else {
            // Fill background with terminal's background color
            int bgColor = emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND];
            mBgPaint.setColor(bgColor);
            canvas.drawRect(0, 0, getWidth(), getHeight(), mBgPaint);

            float rendererW = mRenderer.getFontWidth() * emulator.mColumns;
            float rendererH = mRenderer.getFontLineSpacing() * emulator.mRows;

            if (rendererW > 0 && rendererH > 0) {
                float scaleX = getWidth()  / rendererW;
                float scaleY = getHeight() / rendererH;
                canvas.save();
                canvas.scale(scaleX, scaleY);
                mRenderer.render(emulator, canvas, 0, -1, -1, -1, -1);
                canvas.restore();
            }
        }

        // Border — the stored accent when active, dim when inactive.
        // Read here (not cached) so an accent picked in Settings shows on
        // the next draw without any caller having to re-tint the pips.
        int activeBorder = NewTermuxTheme.getAccentColor(getContext());
        mBorderPaint.setColor(mIsActive ? activeBorder : COLOR_BORDER_INACTIVE);
        float half = BORDER_WIDTH / 2f;
        canvas.drawRect(half, half, getWidth() - half, getHeight() - half, mBorderPaint);
    }
}
