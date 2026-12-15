package fr.looptok.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class Library extends SQLiteOpenHelper {
    static final int IMPORT_VERSION = 2;
    record Track(String id, String title, String artist, String ext, long duration, String fileHash, int importVersion) {
        MediaItem mediaItem(Library library) {
            return new MediaItem.Builder().setMediaId(id).setUri(Uri.fromFile(library.file(this)))
                    .setMediaMetadata(new MediaMetadata.Builder().setTitle(title)
                            .setArtworkData(Artwork.cover(library.context, id), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                            .setArtist(artist.isEmpty() ? "LoopTok" : artist).build()).build();
        }
        String mime() {
            return switch (ext) {
                case "m4a" -> "audio/mp4";
                case "mp3" -> "audio/mpeg";
                case "wav" -> "audio/wav";
                case "ogg" -> "audio/ogg";
                case "aac" -> "audio/aac";
                case "flac" -> "audio/flac";
                case "amr" -> "audio/amr";
                default -> "audio/" + ext;
            };
        }
    }

    private static Library instance;
    private final Context context;
    private final File directory;
    private static final String COLUMNS = "id,title,artist,ext,duration,file_hash,import_version";

    static synchronized Library get(Context context) {
        if (instance == null) instance = new Library(context.getApplicationContext());
        return instance;
    }

    private Library(Context context) {
        super(context, "library.db", null, 2);
        this.context = context;
        directory = new File(context.getFilesDir(), "audio");
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tracks (id TEXT PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, ext TEXT NOT NULL, duration INTEGER NOT NULL, created INTEGER NOT NULL, file_hash TEXT NOT NULL, import_version INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX tracks_file ON tracks(file_hash)");
        db.execSQL("CREATE TABLE aliases (source TEXT PRIMARY KEY, track TEXT NOT NULL REFERENCES tracks(id) ON DELETE CASCADE)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE tracks ADD COLUMN file_hash TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE tracks ADD COLUMN import_version INTEGER NOT NULL DEFAULT 1");
            db.execSQL("UPDATE tracks SET file_hash=id");
            db.execSQL("CREATE INDEX tracks_file ON tracks(file_hash)");
        }
    }

    @Override public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        // A replaced file may still be playing. Reclaim it on the next launch.
        File[] stored = directory.listFiles();
        if (stored == null) return;
        java.util.HashSet<String> inUse = new java.util.HashSet<>();
        try (Cursor c = db.rawQuery("SELECT file_hash || '.' || ext FROM tracks", null)) {
            while (c.moveToNext()) inUse.add(c.getString(0));
        }
        for (File f : stored) if (f.getName().matches("[0-9a-f]{64}\\.[a-z0-9]+") && !inUse.contains(f.getName())) f.delete();
    }

    File file(Track track) { return new File(directory, track.fileHash + "." + track.ext); }
    boolean current(Track track) { return track != null && track.importVersion >= IMPORT_VERSION && file(track).isFile(); }

    private static Track read(Cursor c) {
        return new Track(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getString(5), c.getInt(6));
    }
    List<Track> all() {
        ArrayList<Track> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT " + COLUMNS + " FROM tracks ORDER BY created DESC, rowid DESC", null)) {
            while (cursor.moveToNext()) result.add(read(cursor));
        }
        return result;
    }
    Track byId(String id) { return lookup("id = ?", id); }
    Track bySource(String source) { return lookup("id = (SELECT track FROM aliases WHERE source = ?)", source); }
    private Track lookup(String where, String value) {
        if (value == null) return null;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLUMNS + " FROM tracks WHERE " + where, new String[]{value})) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    private static String digest(File file) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) sha.update(buf, 0, n);
        }
        StringBuilder id = new StringBuilder(64);
        for (byte b : sha.digest()) id.append(String.format(Locale.ROOT, "%02x", b & 255));
        return id.toString();
    }

    Track save(File audio, String ext, long duration, String title, String artist, Track previous, String... sources) throws Exception {
        return store(audio, digest(audio), ext, duration, title, artist, previous, SaveMode.IMPORT, sources);
    }

    Track saveEdit(File audio, long duration, Track source, boolean copy) throws Exception {
        return store(audio, digest(audio), "wav", duration, source.title, source.artist, source,
                copy ? SaveMode.COPY : SaveMode.REPLACE);
    }

    private enum SaveMode { IMPORT, REPLACE, COPY }

    private String copyTitle(String title) {
        int end = Math.min(160, title.length());
        if (end > 0 && Character.isHighSurrogate(title.charAt(end - 1))) end--;
        String base = title.substring(0, end).trim();
        String name = base + " (modifié)";
        for (int i = 2; lookup("title = ?", name) != null; i++) name = base + " (modifié " + i + ")";
        return name;
    }

    private synchronized Track store(File audio, String hash, String ext, long duration, String title,
                                     String artist, Track previous, SaveMode mode, String... sources) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Track existing = previous == null ? null : byId(previous.id);
            if (mode == SaveMode.IMPORT) {
                if (existing == null) existing = lookup("file_hash = ?", hash);
            } else {
                if (existing == null || !existing.fileHash.equals(previous.fileHash))
                    throw new IOException("Le son a changé depuis l’ouverture de l’éditeur.");
                artist = existing.artist;
                if (mode == SaveMode.COPY) {
                    // Identical edits can share the audio file, but each copy owns its library row.
                    title = copyTitle(existing.title);
                    existing = null;
                }
            }
            String id = existing != null ? existing.id : hash;
            if (existing == null && byId(id) != null) id = java.util.UUID.randomUUID().toString();
            Track track = new Track(id, existing == null ? clean(title, "Son importé") : existing.title,
                    clean(artist, existing == null ? "" : existing.artist), ext, duration, hash, IMPORT_VERSION);
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Stockage indisponible.");
            File target = file(track);
            if (!target.isFile() && !audio.renameTo(target)) throw new IOException("Impossible de conserver ce fichier.");
            ContentValues row = new ContentValues();
            row.put("title", track.title); row.put("artist", track.artist);
            row.put("ext", track.ext); row.put("duration", track.duration);
            row.put("file_hash", hash); row.put("import_version", IMPORT_VERSION);
            if (existing == null) {
                row.put("id", track.id); row.put("created", System.currentTimeMillis());
                db.insertOrThrow("tracks", null, row);
            } else db.update("tracks", row, "id=?", new String[]{track.id});
            for (String source : sources) {
                if (source != null) db.execSQL("INSERT OR REPLACE INTO aliases(source, track) VALUES (?,?)", new Object[]{source,track.id});
            }
            db.setTransactionSuccessful();
            return track;
        } finally { db.endTransaction(); }
    }

    synchronized void rename(Track track, String name) {
        getWritableDatabase().execSQL("UPDATE tracks SET title = ? WHERE id = ?", new Object[]{clean(name, track.title),track.id});
    }
    synchronized void remove(Track track) {
        getWritableDatabase().delete("tracks", "id = ?", new String[]{track.id});
        PlaybackLevels.forget(context, track.id);
        if (lookup("file_hash = ?", track.fileHash) == null) file(track).delete();
    }
    static String clean(String value, String fallback) {
        if (value == null) return fallback;
        String compact = value.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return compact.isEmpty() ? fallback : compact.substring(0, Math.min(compact.length(), 180));
    }
}
