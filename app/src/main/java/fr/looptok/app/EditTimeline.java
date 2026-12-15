package fr.looptok.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Each part refers to whole, interleaved frames in the original decoded sound. */
final class EditTimeline {
    record Part(long start, long length) {}

    final List<Part> parts;
    final long frames;

    EditTimeline(long frames) {
        this(List.of(new Part(0, frames)), frames);
    }

    private EditTimeline(List<Part> parts, long frames) {
        if (frames <= 0) throw new IllegalArgumentException("Empty timeline");
        this.parts = Collections.unmodifiableList(parts);
        this.frames = frames;
    }

    EditTimeline keep(long from, long to) {
        checkRange(from, to);
        if (from == 0 && to == frames) return this;
        List<Part> result = new ArrayList<>();
        appendRange(result, from, to);
        return new EditTimeline(result, to - from);
    }

    EditTimeline remove(long from, long to) {
        checkRange(from, to);
        List<Part> result = new ArrayList<>();
        appendRange(result, 0, from);
        appendRange(result, to, frames);
        return new EditTimeline(result, frames - (to - from));
    }

    private void checkRange(long from, long to) {
        if (from < 0 || from >= to || to > frames) throw new IllegalArgumentException("Invalid selection");
    }

    private void appendRange(List<Part> result, long from, long to) {
        long offset = 0;
        for (Part part : parts) {
            if (offset >= to) break;
            long start = Math.max(0, from - offset);
            long end = Math.min(part.length, to - offset);
            if (start < end) result.add(new Part(part.start + start, end - start));
            offset += part.length;
        }
    }
}
