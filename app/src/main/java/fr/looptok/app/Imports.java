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
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Imports {
    interface Listener {
        void onImportProgress(String stage);
        void onImportResult(Library.Track track, String message);
    }
    private record Result(Library.Track track, String message) {}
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
            listener.onImportResult(result.track, result.message);
        }
    }
    private void progress(String message) {
        main.post(() -> { stage = message; publish(); });
    }
    void add(Uri file, String text) {
        SharedMedia item = new SharedMedia();
        if (file != null) item.files.add(file);
        item.link = TikTok.findOrNull(text);
        add(List.of(item));
    }

    void add(List<SharedMedia> items) {
        pending++;
        if (pending == 1) stage = "Importation du son…";
        publish();
        queue.execute(() -> {
            List<Result> completed = new ArrayList<>();
            for (SharedMedia item : items) {
                try {
                    Result result = importShared(item);
                    if (result != null) completed.add(result);
                } catch (Exception e) {
                    completed.add(new Result(null, failure(e)));
                }
            }
            if (completed.isEmpty()) completed.add(new Result(null,
                    "Ce partage ne contient ni lien TikTok ni fichier audio ou vidéo."));
            main.post(() -> { pending--; results.addAll(completed); publish(); });
        });
    }

    private static String failure(Exception e) {
        Log.w("LoopTokImport", "Import failed: " + e.getClass().getSimpleName());
        if (e instanceof UnknownHostException || e instanceof SocketTimeoutException)
            return "Connexion à TikTok impossible. Vérifie ta connexion puis réessaie.";
        if (e instanceof FileNotFoundException || e instanceof SecurityException)
            return "Ce fichier est inaccessible. Choisis-le à nouveau dans Fichiers.";
        if (e instanceof IOException && e.getMessage() != null && e.getMessage().matches("^(TikTok|La |Le |L’|Ce |Cette |Partage|Impossible|Stockage|Piste|Encodage).*"))
            return e.getMessage();
        return "Impossible d’importer ce son. Essaie un fichier audio ou vidéo.";
    }

    private Result importShared(SharedMedia item) throws Exception {
        Exception failure = null;
        if (item.link != null) {
            try { return importOne(null, item.link); }
            catch (IOException e) { failure = e; }
        }
        for (Uri file : item.files) {
            try {
                String type = contentType(file);
                if (type.startsWith("image/")) continue;
                if (type.startsWith("text/")) {
                    TikTok.Link link = attachedLink(file, type.startsWith("text/html"));
                    if (link != null && (item.link == null || !item.link.url().equals(link.url())))
                        return importOne(null, link);
                    continue;
                }
                return importOne(file, null);
            } catch (IOException | SecurityException e) {
                if (failure == null) failure = e;
            }
        }
        if (failure != null) throw failure;
        return null;
    }

    private String contentType(Uri file) {
        try {
            String type = context.getContentResolver().getType(file);
            return type == null ? "" : type;
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private TikTok.Link attachedLink(Uri file, boolean html) throws IOException {
        try (InputStream stream = context.getContentResolver().openInputStream(file)) {
            if (stream == null) throw new FileNotFoundException();
            InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
            char[] buffer = new char[2048];
            StringBuilder text = new StringBuilder();
            int limit = 64 * 1024;
            while (text.length() < limit) {
                int count = reader.read(buffer, 0, Math.min(buffer.length, limit - text.length()));
                if (count < 0) break;
                text.append(buffer, 0, count);
            }
            return SharedMedia.linkIn(text, html);
        }
    }

    private Result importOne(Uri uri, TikTok.Link link) throws Exception {
        String alias = link == null ? null : link.key();
        Library.Track existing = library.bySource(alias);
        if (library.current(existing)) return new Result(existing, "Son déjà enregistré");
        File input = File.createTempFile("looptok-import-", ".source", context.getCacheDir());
        File output = null;
        try {
            output = File.createTempFile("looptok-import-", ".audio", context.getCacheDir());
            String name, artist = null, canonical = null;
            String message = "Son enregistré";
            AudioFiles.Audio audio;
            float loudness = Float.NaN;
            if (uri != null) {
                if (!"content".equals(uri.getScheme())) throw new IOException("Ce type de partage est incompatible.");
                name = displayName(uri);
                try (InputStream stream = context.getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(input)) {
                    if (stream == null) throw new FileNotFoundException();
                    AudioFiles.copy(stream, out, AudioFiles.MAX_INPUT);
                }
                progress("Enregistrement de l’audio…");
                audio = AudioFiles.extract(input, output);
                name = Library.clean(audio.title(), name);
            } else {
                progress("Ouverture du lien TikTok…");
                TikTok client = new TikTok();
                TikTok.Media media = client.resolve(context, link);
                canonical = media.page().key();
                Library.Track canonicalTrack = library.bySource(canonical);
                if (canonicalTrack != null) existing = canonicalTrack;
                if (library.current(existing)) return new Result(existing, "Son déjà enregistré");
                progress("Téléchargement du son…");
                TikTok.Download download = client.downloadAudio(context, media, input, output);
                audio = download.audio();
                TikTok.AudioSource source = download.source();
                name = source.title();
                artist = source.artist();
                loudness = source.loudness();
                if (source.music() && !media.page().sound()) {
                    // A soundtrack can differ from the clip. Keep their library identities separate.
                    alias = null;
                    canonical = media.soundPage() == null ? null : media.soundPage().key();
                    existing = library.bySource(canonical);
                    if (library.current(existing)) return new Result(existing, "Son associé déjà enregistré");
                    message = "Son associé enregistré";
                }
            }
            Library.Track saved = library.save(audio.file(), audio.ext(), audio.duration(), name, artist == null ? audio.artist() : artist, existing,
                    alias, canonical);
            PlaybackLevels.remember(context, saved.id(), loudness);
            return new Result(saved, message);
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
