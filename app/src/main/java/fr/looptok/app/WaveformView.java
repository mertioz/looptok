package fr.looptok.app;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

final class WaveformView extends View {
    interface Listener {
        void select(long from, long to);
        void seek(long frame);
    }

    private enum Handle { START, END, CURSOR }
    private static final int PLUM = 0xff694686;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Ui ui;
    private final EditSession edit;
    private final Listener listener;
    private final int grip, inset;
    private EditTimeline drawn;
    private float[] bars;
    private String[] ticks;
    private Handle handle;
    private float downX;
    private long downFrame;

    WaveformView(Ui ui, EditSession edit, Listener listener) {
        super(ui.c);
        this.ui = ui;
        this.edit = edit;
        this.listener = listener;
        grip = ui.dp(19);
        inset = grip + ui.dp(3);
        paint.setTypeface(ui.font(540));
        paint.setTextSize(ui.dp(11));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private int width() { return Math.max(1, getWidth() - 2 * inset); }
    private float x(long frame) { return inset + (float) ((double) frame * width() / edit.timeline.frames); }

    private void updateBars() {
        int count = Math.max(1, width() / ui.dp(4));
        if (drawn == edit.timeline && bars != null && bars.length == count) return;
        drawn = edit.timeline;
        bars = edit.sound.waveform(drawn, count);
        int intervals = width() > ui.dp(263) ? 4 : 2;
        long duration = edit.sound.millis(drawn.frames);
        ticks = new String[intervals + 1];
        for (int i = 0; i <= intervals; i++) {
            long ms = Math.round((double) duration * i / intervals);
            if (duration < 5000) ticks[i] = String.format(Locale.FRANCE, "%.2f", ms / 1000.0);
            else ticks[i] = String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        updateBars();
        float left = x(edit.from), right = x(edit.to);
        float top = ui.dp(8), bottom = getHeight() - ui.dp(31);
        float center = (top + bottom) / 2;
        paint.setColor(0xffe2d2f3);
        canvas.drawRect(left, top, right, bottom, paint);
        float step = (float) width() / bars.length;
        paint.setStrokeWidth(ui.dp(2.35f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < bars.length; i++) {
            float mid = inset + step * (i + .5f);
            float amplitude = Math.max(ui.dp(1), bars[i] * (center - top - ui.dp(12)));
            paint.setColor(mid >= left && mid <= right ? PLUM : 0xffc7bfce);
            canvas.drawLine(mid, center - amplitude, mid, center + amplitude, paint);
        }
        long join = 0;
        paint.setColor(0xff916ba9);
        for (EditTimeline.Part part : drawn.parts) {
            join += part.length();
            if (join < drawn.frames) canvas.drawCircle(x(join), bottom + ui.dp(6), ui.dp(2), paint);
        }
        grip(canvas, left - grip, top, bottom);
        grip(canvas, right, top, bottom);
        float playhead = x(edit.cursor);
        paint.setColor(Artwork.INK);
        paint.setStrokeWidth(ui.dp(1.7f));
        canvas.drawLine(playhead, top, playhead, bottom, paint);
        canvas.drawCircle(playhead, top, ui.dp(3.5f), paint);
        paint.setColor(Artwork.MUTED);
        paint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < ticks.length; i++) {
            float pos = inset + width() * i / (float) (ticks.length - 1);
            canvas.drawText(ticks[i], pos, getHeight() - ui.dp(5), paint);
        }
    }

    private void grip(Canvas canvas, float left, float top, float bottom) {
        paint.setColor(PLUM);
        float center = (top + bottom) / 2;
        canvas.drawRoundRect(left, top - ui.dp(2), left + grip, bottom + ui.dp(2), ui.dp(7), ui.dp(7), paint);
        paint.setStrokeWidth(ui.dp(2.5f));
        paint.setColor(Color.WHITE);
        canvas.drawLine(left + grip / 2f, center - ui.dp(9), left + grip / 2f, center + ui.dp(9), paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        float px = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = px;
                float left = x(edit.from), right = x(edit.to);
                float leftDistance = Math.abs(px - left + grip / 2f);
                float rightDistance = Math.abs(px - right - grip / 2f);
                if (Math.min(leftDistance, rightDistance) <= ui.dp(24)) {
                    handle = leftDistance <= rightDistance ? Handle.START : Handle.END;
                    downFrame = handle == Handle.START ? edit.from : edit.to;
                } else {
                    handle = Handle.CURSOR;
                    move(px);
                }
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            case MotionEvent.ACTION_MOVE -> move(px);
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    move(px);
                    performClick();
                }
                getParent().requestDisallowInterceptTouchEvent(false);
                handle = null;
            }
        }
        return true;
    }

    private void move(float px) {
        if (handle == null) return;
        double framesPerPixel = (double) edit.timeline.frames / width();
        long frame = handle == Handle.CURSOR ? Math.round((px - inset) * framesPerPixel)
                : downFrame + Math.round((px - downX) * framesPerPixel);
        long min = Math.max(1, Math.min(edit.sound.frame(1), edit.timeline.frames));
        switch (handle) {
            case START -> listener.select(Math.max(0, Math.min(edit.to - min, frame)), edit.to);
            case END -> listener.select(edit.from, Math.min(edit.timeline.frames, Math.max(edit.from + min, frame)));
            case CURSOR -> listener.seek(Math.max(edit.from, Math.min(edit.to - 1, frame)));
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
