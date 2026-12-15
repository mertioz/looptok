package fr.looptok.app;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSourceInputStream;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;

/** A seekable WAV view of the kept frames. Preview and save read exactly the same bytes. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class EditedWave extends BaseDataSource {
    private static final Uri URI = Uri.parse("looptok:///selection.wav");
    private final File pcm;
    private final byte[] header;
    private final long[] starts, offsets;
    private final long size;
    private RandomAccessFile file;
    private long position, limit;
    private int part;

    private EditedWave(DecodedSound sound, EditTimeline timeline) {
        super(false);
        pcm = sound.pcm;
        int frameSize = sound.format.frameSize();
        long dataSize = timeline.frames * frameSize;
        header = sound.format.header(dataSize);
        size = header.length + dataSize + (dataSize & 1);
        starts = new long[timeline.parts.size() + 1];
        offsets = new long[timeline.parts.size()];
        starts[0] = header.length;
        for (int i = 0; i < timeline.parts.size(); i++) {
            EditTimeline.Part range = timeline.parts.get(i);
            offsets[i] = range.start() * frameSize;
            starts[i + 1] = starts[i] + range.length() * frameSize;
        }
    }

    static MediaSource preview(DecodedSound sound, EditTimeline selection) {
        return new ProgressiveMediaSource.Factory(() -> new EditedWave(sound, selection))
                .createMediaSource(MediaItem.fromUri(URI));
    }

    static void write(DecodedSound sound, EditTimeline timeline, File destination) throws IOException {
        EditedWave wave = new EditedWave(sound, timeline);
        try (DataSourceInputStream in = new DataSourceInputStream(wave, new DataSpec(URI));
             FileOutputStream out = new FileOutputStream(destination)) {
            AudioFiles.copy(in, out, wave.size);
            if (in.bytesRead() != wave.size) throw new EOFException();
            out.getFD().sync();
        }
    }

    @Override public long open(DataSpec spec) throws IOException {
        transferInitializing(spec);
        if (spec.position > size) throw new DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE);
        position = spec.position;
        limit = spec.length == C.LENGTH_UNSET ? size : Math.min(size, position + spec.length);
        part = 0;
        file = new RandomAccessFile(pcm, "r");
        transferStarted(spec);
        return limit - position;
    }

    @Override public int read(byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (position == limit) return C.RESULT_END_OF_INPUT;
        int count = (int) Math.min(length, limit - position);
        if (position < header.length) {
            count = Math.min(count, header.length - (int) position);
            System.arraycopy(header, (int) position, buffer, offset, count);
        } else if (position < starts[offsets.length]) {
            while (position >= starts[part + 1]) part++;
            count = (int) Math.min(count, starts[part + 1] - position);
            file.seek(offsets[part] + position - starts[part]);
            file.readFully(buffer, offset, count);
        } else {
            buffer[offset] = 0; // RIFF word alignment for an odd number of audio bytes.
            count = 1;
        }
        position += count;
        bytesTransferred(count);
        return count;
    }

    @Override public Uri getUri() { return file == null ? null : URI; }

    @Override public void close() throws IOException {
        if (file == null) return;
        try { file.close(); }
        finally {
            file = null;
            transferEnded();
        }
    }
}
