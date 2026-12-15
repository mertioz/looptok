package fr.looptok.app;

import android.media.MediaFormat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;

/** One local PCM file for the whole editing session, independent of the number of cuts. */
final class DecodedSound {
    final File pcm;
    final AudioFiles.WaveFormat format;
    final long frames;
    private final int bucketFrames;
    private final float[] peaks;

    private DecodedSound(File pcm, Writer writer) {
        this.pcm = pcm;
        format = writer.format;
        frames = writer.frames;
        bucketFrames = writer.bucketFrames;
        peaks = writer.peaks;
    }

    static DecodedSound open(File source, File pcm) throws IOException {
        try (FileOutputStream out = new FileOutputStream(pcm)) {
            Writer writer = new Writer(out.getChannel());
            PcmDecoder.decode(source, writer);
            if (writer.frames == 0) throw new IOException("La piste audio est vide.");
            return new DecodedSound(pcm, writer);
        }
    }

    long millis(long frame) { return Math.round(frame * 1000.0 / format.rate()); }
    long frame(long millis) { return Math.round(millis * (double) format.rate() / 1000); }

    /** Collapse the original peaks into the visible bars, skipping every removed interval. */
    float[] waveform(EditTimeline timeline, int count) {
        float[] bars = new float[count];
        long offset = 0;
        float max = 0;
        for (EditTimeline.Part part : timeline.parts) {
            long end = offset + part.length();
            int first = (int) (offset * count / timeline.frames);
            for (int i = first; i < count && i * timeline.frames < end * count; i++) {
                long from = part.start() + Math.max(0, i * timeline.frames / count - offset);
                long to = part.start() + Math.min(part.length(), ((i + 1) * timeline.frames + count - 1) / count - offset);
                for (int bucket = (int) (from / bucketFrames); bucket <= (to - 1) / bucketFrames; bucket++)
                    bars[i] = Math.max(bars[i], peaks[bucket]);
                max = Math.max(max, bars[i]);
            }
            offset = end;
        }
        if (max > 0) {
            for (int i = 0; i < count; i++) bars[i] = (float) Math.sqrt(bars[i] / max);
        }
        return bars;
    }

    private static final class Writer implements PcmDecoder.Output {
        private final FileChannel out;
        private AudioFiles.WaveFormat format;
        private long frames;
        private int bucketFrames;
        private float[] peaks = new float[4096];

        Writer(FileChannel out) { this.out = out; }

        @Override public void format(MediaFormat mediaFormat) throws IOException {
            AudioFiles.WaveFormat next = AudioFiles.WaveFormat.from(mediaFormat);
            if (frames > 0 && !next.equals(format)) throw new IOException("Le format change au milieu de la piste.");
            format = next;
            bucketFrames = Math.max(64, format.rate() / 250);
        }

        @Override public void samples(ByteBuffer data) throws IOException {
            if (data.remaining() % format.frameSize() != 0) throw new IOException("Piste audio endommagée.");
            if (frames * format.frameSize() + data.remaining() > AudioFiles.MAX_INPUT)
                throw new IOException("Le son décompressé dépasse la limite de 512 Mo.");
            int start = data.position();
            while (data.hasRemaining()) {
                int bucket = (int) (frames / bucketFrames);
                if (bucket == peaks.length) peaks = Arrays.copyOf(peaks, peaks.length * 2);
                float peak = peaks[bucket];
                int count = Math.min(bucketFrames - (int) (frames % bucketFrames), data.remaining() / format.frameSize());
                for (int i = 0; i < count * format.channels(); i++) {
                    float sample = (float) Math.abs(PcmDecoder.sample(data, format.encoding()));
                    if (Float.isFinite(sample)) peak = Math.max(peak, sample);
                }
                peaks[bucket] = peak;
                frames += count;
            }
            data.position(start);
            while (data.hasRemaining()) out.write(data);
        }
    }
}
