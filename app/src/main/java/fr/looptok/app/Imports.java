package fr.looptok.app;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Imports {
    interface Listener {
        void onImportProgress(String stage);
        void onImportResult(Library.Track track, String failure);
    }
    private record Result(Library.Track track, String error) {}
    private static Imports instance;
    static synchronized Imports get(Context c) {
        if (instance == null) instance = new Imports(c.getApplicationContext());
        return instance;
    }

    private final ExecutorService queue = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Result> results = new ArrayDeque<>();
    private final Context context;
    private final Library library;
    private Listener listener;
    private int pending;
    private String stage;
    private Imports(Context context) {
        this.context = context;
        library = Library.get(context);
        queue.execute(() -> {
            File[] stale = context.getCacheDir().listFiles((dir,name) -> name.startsWith("looptok-import-"));
            if (stale != null) for (File file : stale) file.delete();
        });
    }
    void attach(Listener next) { listener = next; publish(); }
    void detach(Listener owner) { if (listener == owner) listener = null; }
    private void publish() {
        if (listener == null) return;
        listener.onImportProgress(pending == 0 ? null : stage);
        while (listener != null && !results.isEmpty()) {
            Result result = results.remove();
            listener.onImportResult(result.track, result.error);
        }
    }
    private void progress(String message) {
        main.post(() -> { stage = message; publish(); });
    }
    void add(Uri file, String text) {
        pending++;
        if (pending == 1) stage = "Importation du son…";
        publish();
        queue.execute(() -> {
            Result result;
            try { result = new Result(importOne(file, text), null); }
            catch (Exception e) {
                Log.w("LoopTokImport", "Import failed: " + e.getClass().getSimpleName());
                String message;
                if (e instanceof UnknownHostException || e instanceof SocketTimeoutException)
                    message = "Connexion à TikTok impossible. Vérifie ta connexion puis réessaie.";
                else if (e instanceof FileNotFoundException || e instanceof SecurityException)
                    message = "Ce fichier est inaccessible. Choisis-le à nouveau dans Fichiers.";
                else if (e instanceof IOException && e.getMessage() != null && e.getMessage().matches("^(TikTok|La |Le |L’|Ce |Cette |Partage|Impossible|Stockage|Piste|Encodage).*"))
                    message = e.getMessage();
                else message = "Impossible d’importer ce son. Essaie un fichier audio ou vidéo.";
                result = new Result(null, message);
            }
            Result complete = result;
            main.post(() -> { pending--; results.add(complete); publish(); });
        });
    }

    private Library.Track importOne(Uri uri, String text) throws Exception {
        TikTok.Link link = uri == null ? TikTok.find(text) : null;
        Library.Track existing = link == null ? null : library.bySource(link.key());
        if (library.current(existing)) return existing;
        File input = File.createTempFile("looptok-import-", ".source", context.getCacheDir());
        File output = null;
        try {
            output = File.createTempFile("looptok-import-", ".audio", context.getCacheDir());
            String name, artist = null, canonical = null;
            float loudness = Float.NaN;
            if (uri != null) {
                if (!"content".equals(uri.getScheme())) throw new IOException("Ce type de partage est incompatible.");
                name = displayName(uri);
                try (InputStream stream = context.getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(input)) {
                    if (stream == null) throw new FileNotFoundException();
                    AudioFiles.copy(stream, out, AudioFiles.MAX_INPUT);
                }
            } else {
                progress("Ouverture du lien TikTok…");
                TikTok client = new TikTok();
                TikTok.Media media = client.resolve(context, link);
                canonical = media.key();
                Library.Track canonicalTrack = library.bySource(canonical);
                if (canonicalTrack != null) existing = canonicalTrack;
                if (library.current(existing)) return existing;
                progress("Téléchargement du son…");
                client.download(media, input);
                name = media.title();
                artist = media.artist();
                loudness = media.loudness();
            }
            progress("Enregistrement de l’audio…");
            AudioFiles.Audio audio = AudioFiles.extract(input, output);
            if (uri != null) name = Library.clean(audio.title(), name);
            Library.Track saved = library.save(audio.file(), audio.ext(), audio.duration(), name, artist == null ? audio.artist() : artist, existing,
                    link == null ? null : link.key(), canonical);
            PlaybackLevels.remember(context, saved.id(), loudness);
            return saved;
        } finally {
            input.delete();
            if (output != null) output.delete();
        }
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null) return Library.clean(name.replaceFirst("\\.[a-zA-Z0-9]{1,6}$", ""), "Son importé");
            }
        } catch (RuntimeException ignored) {}
        return "Son importé";
    }
}
