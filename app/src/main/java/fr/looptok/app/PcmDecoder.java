package fr.looptok.app;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;

import java.io.File;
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

    static double sample(ByteBuffer pcm, int encoding) {
        return switch (encoding) {
            case AudioFormat.ENCODING_PCM_FLOAT -> pcm.getFloat();
            case AudioFormat.ENCODING_PCM_32BIT -> pcm.getInt() / 2147483648.0;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED ->
                    ((pcm.get() & 255) | ((pcm.get() & 255) << 8) | (pcm.get() << 16)) / 8388608.0;
            case AudioFormat.ENCODING_PCM_8BIT -> ((pcm.get() & 255) - 128) / 128.0;
            default -> pcm.getShort() / 32768.0;
        };
    }

    static void decode(File file, Output sink) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String type = format.getString(MediaFormat.KEY_MIME);
                if (type != null && type.startsWith("audio/")) {
                    extractor.selectTrack(i);
                    decode(extractor, format, sink);
                    return;
                }
            }
            throw new IOException("Ce fichier ne contient aucune piste audio.");
        } finally { extractor.release(); }
    }

    private static void readRaw(MediaExtractor extractor, MediaFormat format, Output sink) throws IOException {
        sink.format(format);
        ByteBuffer data = ByteBuffer.allocateDirect(65536).order(ByteOrder.LITTLE_ENDIAN);
        while (extractor.getSampleTrackIndex() >= 0) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            long size = extractor.getSampleSize();
            if (size > 16 * 1024 * 1024) throw new IOException("Piste audio endommagée.");
            if (size > data.capacity()) data = ByteBuffer.allocateDirect((int) size).order(ByteOrder.LITTLE_ENDIAN);
            data.clear();
            int count = extractor.readSampleData(data, 0);
            if (count < 0) break;
            data.position(0).limit(count);
            sink.samples(data);
            if (!extractor.advance()) break;
        }
    }

    static void decode(MediaExtractor extractor, MediaFormat format, Output sink) throws IOException {
        if (MediaFormat.MIMETYPE_AUDIO_RAW.equals(format.getString(MediaFormat.KEY_MIME))) {
            readRaw(extractor, format, sink);
            return;
        }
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
