package fr.looptok.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Retained across configuration changes. Only decoding and the final write run off the UI thread. */
final class EditSession {
    private static boolean cacheCleaned;
    private final Context context;
    private final Library library;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Future<?> decoding;
    private final ArrayDeque<EditTimeline> undo = new ArrayDeque<>();
    private final ArrayDeque<EditTimeline> redo = new ArrayDeque<>();
    private Runnable listener;
    private File pcm;

    final Library.Track track;
    DecodedSound sound;
    EditTimeline timeline;
    long from, to, cursor;
    boolean saving;
    Library.Track saved;
    String error;

    EditSession(Context context, Library.Track track) {
        this.context = context.getApplicationContext();
        this.library = Library.get(context);
        this.track = track;
        decoding = worker.submit(this::decode);
    }

    private static synchronized File temporary(Context context, String suffix) throws IOException {
        File directory = context.getCacheDir();
        if (!cacheCleaned) {
            File[] leftovers = directory.listFiles((dir, name) -> name.startsWith("looptok-edit-"));
            if (leftovers != null) for (File file : leftovers) file.delete();
            cacheCleaned = true;
        }
        return File.createTempFile("looptok-edit-", suffix, directory);
    }

    void attach(Runnable callback) {
        listener = callback;
        notifyUi();
    }

    void detach() { listener = null; }

    private void notifyUi() {
        if (listener != null) listener.run();
    }

    private void decode() {
        try {
            pcm = temporary(context, ".pcm");
            DecodedSound decoded = DecodedSound.open(library.file(track), pcm);
            main.post(() -> {
                sound = decoded;
                show(new EditTimeline(sound.frames));
                notifyUi();
            });
        } catch (Exception e) {
            main.post(() -> {
                error = e instanceof IOException && e.getMessage() != null && e.getMessage().startsWith("Le son décompressé")
                        ? e.getMessage() : "Impossible d’ouvrir ce son. Vérifie le fichier et l’espace disponible.";
                notifyUi();
            });
        }
    }

    boolean partial() { return from > 0 || to < timeline.frames; }
    boolean changed() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }

    private void show(EditTimeline next) {
        timeline = next;
        from = cursor = 0;
        to = timeline.frames;
    }

    void apply(boolean keep) {
        EditTimeline next = keep ? timeline.keep(from, to) : timeline.remove(from, to);
        undo.push(timeline);
        redo.clear();
        show(next);
    }

    void undo() {
        redo.push(timeline);
        show(undo.pop());
    }

    void redo() {
        undo.push(timeline);
        show(redo.pop());
    }

    void save(boolean copy) {
        if (saving || saved != null || !changed() || partial()) return;
        saving = true;
        EditTimeline edit = timeline;
        notifyUi();
        worker.execute(() -> {
            File result = null;
            try {
                result = temporary(context, ".wav");
                EditedWave.write(sound, edit, result);
                long duration = Math.max(1, sound.millis(edit.frames));
                Library.Track stored = library.saveEdit(result, duration, track, copy);
                if (copy) PlaybackLevels.copySettings(context, track.id(), stored.id());
                main.post(() -> {
                    saved = stored;
                    saving = false;
                    notifyUi();
                });
            } catch (Exception e) {
                main.post(() -> {
                    saving = false;
                    error = "Le son a changé depuis l’ouverture de l’éditeur.".equals(e.getMessage())
                            ? e.getMessage() : "Enregistrement impossible. Vérifie l’espace disponible puis réessaie.";
                    notifyUi();
                });
            } finally {
                if (result != null) result.delete();
            }
        });
    }

    void close() {
        detach();
        decoding.cancel(true);
        worker.execute(() -> { if (pcm != null) pcm.delete(); });
        worker.shutdown();
    }
}
