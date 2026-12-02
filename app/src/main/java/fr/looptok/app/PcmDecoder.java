package fr.looptok.app;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class PcmDecoder {
    interface Output {
        void format(MediaFormat format) throws IOException;
        void samples(ByteBuffer data) throws IOException;
    }

    static int bytesPerSample(int encoding) throws IOException {
        return switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT -> 1;
            case AudioFormat.ENCODING_DEFAULT, AudioFormat.ENCODING_PCM_16BIT -> 2;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3;
            case AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 4;
            default -> throw new IOException("Encodage PCM non pris en charge.");
        };
    }

    static void decode(MediaExtractor extractor, MediaFormat format, Output sink) throws IOException {
        MediaCodec decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
        try {
            decoder.configure(format, null, null, 0);
            decoder.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputEnded = false, outputEnded = false, formatSent = false;
            long lastProgress = SystemClock.elapsedRealtime();
            while (!outputEnded) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                if (!inputEnded) {
                    int slot = decoder.dequeueInputBuffer(10000);
                    if (slot >= 0) {
                        int size = extractor.readSampleData(decoder.getInputBuffer(slot), 0);
                        inputEnded = size < 0;
                        decoder.queueInputBuffer(slot, 0, Math.max(0, size), inputEnded ? 0 : extractor.getSampleTime(),
                                inputEnded ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                        if (!inputEnded) extractor.advance();
                        lastProgress = SystemClock.elapsedRealtime();
                    }
                }
                int index = decoder.dequeueOutputBuffer(info, 10000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    sink.format(decoder.getOutputFormat());
                    formatSent = true;
                } else if (index >= 0) {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!formatSent) {
                            sink.format(decoder.getOutputFormat(index));
                            formatSent = true;
                        }
                        ByteBuffer data = decoder.getOutputBuffer(index);
                        data.position(info.offset).limit(info.offset + info.size);
                        sink.samples(data.order(ByteOrder.LITTLE_ENDIAN));
                    }
                    outputEnded = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    decoder.releaseOutputBuffer(index, false);
                    lastProgress = SystemClock.elapsedRealtime();
                }
                if (SystemClock.elapsedRealtime() - lastProgress > 15000) throw new IOException("Le décodage de cette piste a échoué.");
            }
        } finally { decoder.release(); }
    }
}
