package fr.looptok.app;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import java.nio.ByteBuffer;

/** Applies playback gain and links the peak limiter across channels to preserve the stereo image. */
@UnstableApi
final class PlaybackGain extends BaseAudioProcessor {
    private volatile float target = 1f;
    private float gain = 1f, limiter = 1f, release, smoothing;
    void setDecibels(float db) { target = (float) Math.pow(10, db / 20); }

    @Override protected AudioFormat onConfigure(AudioFormat format) throws AudioProcessor.UnhandledAudioFormatException {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw new AudioProcessor.UnhandledAudioFormatException(format);
        release = (float) (1 - Math.exp(-1 / (.040 * format.sampleRate)));
        smoothing = (float) (1 - Math.exp(-1 / (.008 * format.sampleRate)));
        return format;
    }

    @Override protected void onFlush() { gain = target; limiter = 1f; }

    @Override public void queueInput(ByteBuffer input) {
        int bytes = input.remaining();
        ByteBuffer output = replaceOutputBuffer(bytes);
        float desired = target;
        if (desired == 1f && gain == 1f && limiter == 1f) {
            output.put(input);
        } else {
            int channels = inputAudioFormat.channelCount;
            while (input.remaining() >= channels * 2) {
                gain += (desired - gain) * smoothing;
                if (Math.abs(desired - gain) < .00001f) gain = desired;
                int peak = 0;
                for (int c = 0; c < channels; c++)
                    peak = Math.max(peak, Math.abs((int) input.getShort(input.position() + c * 2)));
                float amplifiedPeak = peak * gain;
                float safe = amplifiedPeak > 32765f ? 32765f / amplifiedPeak : 1f;
                limiter = safe < limiter ? safe : limiter + (safe - limiter) * release;
                if (safe == 1f && limiter > .99999f) limiter = 1f;
                float level = gain * limiter;
                for (int c = 0; c < channels; c++) output.putShort((short) Math.round(input.getShort() * level));
            }
        }
        output.flip();
    }
}
