package fr.looptok.app;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.os.SystemClock;

import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

final class AudioFiles {
    static final long MAX_INPUT = 512L * 1024 * 1024;
    record Audio(File file, String ext, long duration, String title, String artist) {}

    static void copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buffer = new byte[65536];
        long total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > limit) throw new IOException("Ce fichier dépasse la limite de 512 Mo.");
            out.write(buffer, 0, n);
        }
        if (total == 0) throw new EOFException("Le fichier reçu est vide.");
    }

    static Audio extract(File input, File output) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(input.getAbsolutePath());
            int audioIndex = -1;
            boolean hasVideo = false;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                String type = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (type != null && type.startsWith("audio/") && audioIndex < 0) audioIndex = i;
                if (type != null && type.startsWith("video/")) hasVideo = true;
            }
            if (audioIndex < 0) throw new IOException("Ce fichier ne contient aucune piste audio.");
            MediaFormat format = extractor.getTrackFormat(audioIndex);
            long duration = format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) / 1000 : 0;
            String title = null, artist = null;
            try (MediaMetadataRetriever meta = new MediaMetadataRetriever()) {
                meta.setDataSource(input.getAbsolutePath());
                title = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                artist = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                if (duration <= 0) {
                    String raw = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (raw != null) duration = Long.parseLong(raw);
                }
            } catch (Exception ignored) { /* Track format may already provide the duration. */ }

            String mime = format.getString(MediaFormat.KEY_MIME);
            String ext = hasVideo ? null : standaloneFormat(input, mime);
            if (ext != null) return new Audio(input, ext, duration, title, artist);
            if (hasVideo && MediaFormat.MIMETYPE_AUDIO_AAC.equals(mime) && isMp4(input)) {
                try {
                    if (Mp4Audio.copy(input, output)) return new Audio(output, "m4a", duration, title, artist);
                } catch (IOException | RuntimeException unsupportedLayout) {
                    // The platform muxer also handles fragmented MP4 and other container layouts.
                }
            }
            extractor.selectTrack(audioIndex);
            if (MediaFormat.MIMETYPE_AUDIO_AAC.equals(mime)) {
                long extractedDuration = writeM4a(extractor, format, output);
                return new Audio(output, "m4a", duration > 0 ? duration : extractedDuration, title, artist);
            }
            long pcmDuration = decodeWave(extractor, format, output);
            return new Audio(output, "wav", pcmDuration, title, artist);
        } catch (RuntimeException e) {
            throw new IOException("Le format de cette piste audio est illisible.", e);
        } finally { extractor.release(); }
    }

    private static boolean isMp4(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            if (in.length() < 12) return false;
            in.seek(4);
            return in.readInt() == 0x66747970;
        }
    }

    private static String standaloneFormat(File input, String mime) throws IOException {
        byte[] bytes = new byte[16];
        try (FileInputStream in = new FileInputStream(input)) {
            if (in.read(bytes) < 12) return null;
        }
        String header = new String(bytes, StandardCharsets.ISO_8859_1);
        if (header.startsWith("ftyp", 4) && MediaFormat.MIMETYPE_AUDIO_AAC.equals(mime)) return "m4a";
        if (header.startsWith("RIFF") && header.startsWith("WAVE", 8)) return "wav";
        if (header.startsWith("fLaC")) return "flac";
        if (header.startsWith("OggS")) return "ogg";
        if (header.startsWith("#!AMR")) return "amr";
        boolean sync = (bytes[0] & 255) == 255 && (bytes[1] & 224) == 224;
        if ((header.startsWith("ID3") || sync) && MediaFormat.MIMETYPE_AUDIO_MPEG.equals(mime)) return "mp3";
        if (sync && MediaFormat.MIMETYPE_AUDIO_AAC.equals(mime)) return "aac";
        return null;
    }

    private static long writeM4a(MediaExtractor ex, MediaFormat format, File out) throws IOException {
        MediaMuxer mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int track = mux.addTrack(format);
            mux.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            ByteBuffer data = ByteBuffer.allocateDirect(65536);
            long first = Long.MIN_VALUE, last = 0;
            // AAC priming can give the first packet a negative timestamp on Android.
            while (ex.getSampleTrackIndex() >= 0) {
                if (ex.getSampleTime() < 0) { ex.advance(); continue; }
                long size = ex.getSampleSize();
                if (size > 16 * 1024 * 1024) throw new IOException("Piste audio endommagée.");
                if (size > data.capacity()) data = ByteBuffer.allocateDirect((int) size);
                data.clear();
                int n = ex.readSampleData(data, 0);
                if (n < 0) break;
                long time = ex.getSampleTime();
                if (first == Long.MIN_VALUE) first = time;
                last = time - first;
                int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, n, last, flags);
                mux.writeSampleData(track, data, info);
                ex.advance();
            }
            if (first == Long.MIN_VALUE) throw new IOException("La piste audio est vide.");
            long end = format.getLong(MediaFormat.KEY_DURATION, 0);
            if (end > last) {
                info.set(0, 0, end, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                mux.writeSampleData(track, data, info);
            }
            mux.stop();
            return last / 1000;
        } finally { mux.release(); }
    }

    private static long decodeWave(MediaExtractor extractor, MediaFormat format, File out) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(out, "rw")) {
            file.setLength(0);
            file.write(new byte[44]);
            WaveOutput wave = new WaveOutput(file);
            PcmDecoder.decode(extractor, format, wave);
            return wave.finish();
        }
    }

    /** Preserve PCM precision for containers which need decoding, including float and 24-bit audio. */
    private static final class WaveOutput implements PcmDecoder.Output {
        private final RandomAccessFile file;
        private WaveFormat format;
        private long length;

        WaveOutput(RandomAccessFile file) { this.file = file; }

        @Override public void format(MediaFormat output) throws IOException {
            WaveFormat next = WaveFormat.from(output);
            if (length > 0 && !next.equals(format))
                throw new IOException("Le format change au milieu de la piste.");
            format = next;
        }

        @Override public void samples(ByteBuffer data) throws IOException {
            if (data.remaining() % format.frameSize() != 0) throw new IOException("Piste audio endommagée.");
            length += data.remaining();
            if (length > MAX_INPUT) throw new IOException("La piste décompressée dépasse 512 Mo.");
            while (data.hasRemaining()) file.getChannel().write(data);
        }

        long finish() throws IOException {
            if (length == 0) throw new IOException("La piste audio est vide.");
            if ((length & 1) != 0) file.write(0);
            file.seek(0);
            file.write(format.header(length));
            return length * 1000L / ((long) format.rate() * format.frameSize());
        }
    }

    record WaveFormat(int rate, int channels, int encoding, int bytes) {
        static WaveFormat from(MediaFormat format) throws IOException {
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            if (channels < 1 || channels > 32 || rate <= 0) throw new IOException("Format audio incompatible.");
            return new WaveFormat(rate, channels, encoding, PcmDecoder.bytesPerSample(encoding));
        }

        int frameSize() { return channels * bytes; }

        byte[] header(long dataSize) {
            int align = channels * bytes;
            int padding = (int) (dataSize & 1);
            ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            h.putInt(0x46464952).putInt((int) dataSize + padding + 36).putInt(0x45564157).putInt(0x20746d66);
            h.putInt(16).putShort((short) (encoding == AudioFormat.ENCODING_PCM_FLOAT ? 3 : 1));
            h.putShort((short) channels).putInt(rate).putInt(rate * align).putShort((short) align);
            h.putShort((short) (bytes * 8)).putInt(0x61746164).putInt((int) dataSize);
            return h.array();
        }
    }
}
