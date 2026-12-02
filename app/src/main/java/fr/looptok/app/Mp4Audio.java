package fr.looptok.app;

import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.containers.mp4.MP4Util;
import org.jcodec.containers.mp4.boxes.Box;
import org.jcodec.containers.mp4.boxes.DataRefBox;
import org.jcodec.containers.mp4.boxes.FullBox;
import org.jcodec.containers.mp4.boxes.MovieBox;
import org.jcodec.containers.mp4.boxes.NodeBox;
import org.jcodec.containers.mp4.boxes.TrakBox;
import org.jcodec.movtool.Flatten;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** Copies MP4 audio chunks together with their codec setup, edit list and gapless timing. */
final class Mp4Audio {
    static boolean copy(File source, File destination) throws IOException {
        try (SeekableByteChannel input = NIOUtils.readableChannel(source)) {
            MP4Util.Movie movie = MP4Util.parseFullMovieChannel(input);
            if (movie == null || movie.getFtyp() == null) return false;
            MovieBox moov = movie.getMoov();
            List<TrakBox> tracks = moov.getAudioTracks();
            if (tracks.isEmpty() || NodeBox.findFirst(moov, NodeBox.class, "mvex") != null) return false;
            TrakBox audio = tracks.get(0);
            if (audio.getStsz() == null || audio.getStsc() == null || audio.getSampleCount() == 0) return false;

            DataRefBox refs = NodeBox.findFirstPath(audio, DataRefBox.class, Box.path("mdia.minf.dinf.dref"));
            if (refs == null || refs.getBoxes().size() != 1) return false;
            Box reference = refs.getBoxes().get(0);
            if (!(reference instanceof FullBox box) || (box.getFlags() & 1) == 0) return false;

            moov.getBoxes().removeIf(boxInMovie -> boxInMovie instanceof TrakBox && boxInMovie != audio);
            moov.setDuration(audio.getDuration());
            audio.setDataRef("file://input");
            // Read only from this already-open file. Never resolve a path from media metadata.
            Flatten writer = new Flatten() {
                @Override protected SeekableByteChannel[][] getInputs(MovieBox ignored) {
                    return new SeekableByteChannel[][]{{input}};
                }
            };
            try (SeekableByteChannel output = NIOUtils.writableChannel(destination)) {
                writer.flattenChannel(movie, output);
            }
            return true;
        }
    }
}
