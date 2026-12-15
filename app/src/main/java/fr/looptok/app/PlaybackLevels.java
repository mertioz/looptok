package fr.looptok.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Playback preferences and integrated loudness are independent of the saved media file. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class PlaybackLevels implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final float TARGET_LUFS = -11f;
    static final int ORIGINAL = 0, STANDARD = 1, LOUD = 2;
    private final Context context;
    private final PlaybackGain processor;
    private final SharedPreferences levels;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private String selected;
    private Future<?> pending;

    PlaybackLevels(Context context, PlaybackGain processor) {
        this.context = context.getApplicationContext();
        this.processor = processor;
        levels = prefs(context);
        levels.registerOnSharedPreferenceChangeListener(this);
    }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("audio-levels", Context.MODE_PRIVATE); }
    static int mode(Context c, String id) { return prefs(c).getInt("mode/" + id, LOUD); }
    static void setMode(Context c, String id, int mode) { prefs(c).edit().putInt("mode/" + id, mode).apply(); }
    static void remember(Context c, String id, float lufs) {
        if (valid(lufs)) prefs(c).edit().putFloat("loudness/" + id, lufs).apply();
    }
    static void copySettings(Context context, String from, String to) {
        SharedPreferences settings = prefs(context);
        SharedPreferences.Editor copy = settings.edit().putInt("mode/" + to, mode(context, from));
        if (settings.contains("loudness/" + from))
            copy.putFloat("loudness/" + to, settings.getFloat("loudness/" + from, Float.NaN));
        copy.apply();
    }
    static void forget(Context c, String id) {
        prefs(c).edit().remove("loudness/" + id).remove("mode/" + id).apply();
    }
    private static boolean valid(float lufs) { return Float.isFinite(lufs) && lufs > -70 && lufs <= 5; }

    void select(String id) {
        if (java.util.Objects.equals(selected, id)) return;
        if (pending != null) pending.cancel(true);
        selected = id;
        update();
        if (id == null || levels.contains("loudness/" + id)) return;
        Library library = Library.get(context);
        Library.Track track = library.byId(id);
        if (track == null) return;
        File file = library.file(track);
        pending = worker.submit(() -> {
            try {
                float measured = LoudnessMeter.measure(file);
                if (Thread.currentThread().isInterrupted()) return;
                main.post(() -> {
                    if (id.equals(selected) && !levels.contains("loudness/" + id))
                        levels.edit().putFloat("loudness/" + id, measured).apply();
                });
            } catch (Exception ignored) { /* Play at the original level if the decoder cannot analyse this file. */ }
        });
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (selected != null && (("mode/" + selected).equals(key) || ("loudness/" + selected).equals(key))) update();
    }
    private void update() {
        float loudness = levels.getFloat("loudness/" + selected, Float.NaN);
        int mode = selected == null ? ORIGINAL : mode(context, selected);
        float db = mode != ORIGINAL && valid(loudness) ? Math.max(0, Math.min(36, TARGET_LUFS - loudness)) : 0;
        if (mode == LOUD) db += 4f;
        processor.setDecibels(db);
    }
    void close() {
        selected = null;
        levels.unregisterOnSharedPreferenceChangeListener(this);
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }
}
