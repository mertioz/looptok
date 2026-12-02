package fr.looptok.app;

import android.media.AudioFormat;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;

/** Integrated K-weighted programme loudness, using 400 ms windows with 75% overlap. */
final class LoudnessMeter implements PcmDecoder.Output {
    private static final double ABSOLUTE_GATE = Math.pow(10, (-70 + .691) / 10);
    private final ArrayList<Double> windows = new ArrayList<>();
    private final double[] recent = new double[4];
    private int rate, channels, encoding, blockFrames, frame, blocks, frameBytes;
    private Biquad[] shelf, highPass;
    private double[] weights;
    private double energy;

    static float measure(File file) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String type = format.getString(MediaFormat.KEY_MIME);
                if (type != null && type.startsWith("audio/")) {
                    extractor.selectTrack(i);
                    LoudnessMeter meter = new LoudnessMeter();
                    PcmDecoder.decode(extractor, format, meter);
                    return meter.integrated();
                }
            }
            return Float.NaN;
        } finally { extractor.release(); }
    }

    @Override public void format(MediaFormat format) throws IOException {
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        frameBytes = PcmDecoder.bytesPerSample(encoding) * channels;
        if (rate < 8000 || channels < 1 || channels > 32) throw new IOException("Format audio incompatible.");
        blockFrames = Math.round(rate / 10f);
        shelf = new Biquad[channels];
        highPass = new Biquad[channels];
        weights = new double[channels];
        int mask = format.getInteger(MediaFormat.KEY_CHANNEL_MASK, 0);
        for (int c = 0; c < channels; c++) {
            shelf[c] = Biquad.shelf(rate);
            highPass[c] = Biquad.highPass(rate);
            int position = Integer.lowestOneBit(mask);
            mask &= ~position;
            weights[c] = switch (position) {
                case AudioFormat.CHANNEL_OUT_LOW_FREQUENCY -> 0;
                case AudioFormat.CHANNEL_OUT_SIDE_LEFT, AudioFormat.CHANNEL_OUT_SIDE_RIGHT,
                        AudioFormat.CHANNEL_OUT_BACK_LEFT, AudioFormat.CHANNEL_OUT_BACK_RIGHT -> 1.41;
                default -> 1;
            };
        }
    }

    @Override public void samples(ByteBuffer pcm) {
        while (pcm.remaining() >= frameBytes) {
            for (int c = 0; c < channels; c++) {
                double sample = switch (encoding) {
                    case AudioFormat.ENCODING_PCM_FLOAT -> pcm.getFloat();
                    case AudioFormat.ENCODING_PCM_32BIT -> pcm.getInt() / 2147483648.0;
                    case AudioFormat.ENCODING_PCM_24BIT_PACKED -> ((pcm.get() & 255) | ((pcm.get() & 255) << 8) | (pcm.get() << 16)) / 8388608.0;
                    case AudioFormat.ENCODING_PCM_8BIT -> ((pcm.get() & 255) - 128) / 128.0;
                    default -> pcm.getShort() / 32768.0;
                };
                double filtered = highPass[c].apply(shelf[c].apply(sample));
                energy += weights[c] * filtered * filtered;
            }
            if (++frame == blockFrames) {
                recent[blocks++ % 4] = energy;
                if (blocks >= 4) windows.add((recent[0] + recent[1] + recent[2] + recent[3]) / (4 * blockFrames));
                energy = 0;
                frame = 0;
            }
        }
    }

    private float integrated() {
        if (windows.isEmpty() && blocks * blockFrames + frame > 0) {
            double sum = energy;
            for (double block : recent) sum += block;
            windows.add(sum / (blocks * blockFrames + frame));
        }
        double gate = Math.max(ABSOLUTE_GATE, averageAbove(ABSOLUTE_GATE) * .1);
        double mean = averageAbove(gate);
        return mean > 0 ? (float) (-.691 + 10 * Math.log10(mean)) : Float.NaN;
    }
    private double averageAbove(double threshold) {
        double sum = 0;
        int count = 0;
        for (double window : windows) if (window >= threshold) { sum += window; count++; }
        return count == 0 ? 0 : sum / count;
    }

    private static final class Biquad {
        final double b0, b1, b2, a1, a2;
        double z1, z2;
        Biquad(double b0, double b1, double b2, double a1, double a2) {
            this.b0=b0; this.b1=b1; this.b2=b2; this.a1=a1; this.a2=a2;
        }
        double apply(double x) {
            double y = b0*x + z1;
            z1 = b1*x - a1*y + z2;
            z2 = b2*x - a2*y;
            return y;
        }
        static Biquad shelf(int rate) {
            double k = Math.tan(Math.PI * 1681.974450955533 / rate);
            double q = .7071752369554196, h = Math.pow(10, 3.999843853973347 / 20);
            double m = Math.pow(h, .4996667741545416), d = 1 + k/q + k*k;
            return new Biquad((h+m*k/q+k*k)/d, 2*(k*k-h)/d, (h-m*k/q+k*k)/d,
                    2*(k*k-1)/d, (1-k/q+k*k)/d);
        }
        static Biquad highPass(int rate) {
            double k = Math.tan(Math.PI * 38.13547087602444 / rate), q = .5003270373238773;
            double d = 1 + k/q + k*k;
            return new Biquad(1,-2,1,2*(k*k-1)/d,(1-k/q+k*k)/d);
        }
    }
}
