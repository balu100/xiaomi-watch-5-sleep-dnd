package com.lindepuu.mibridge.sleep;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/** Pure-Java diagnostic storage policies; never used to decide sleep state. */
final class SleepDiagnosticBuffer {
    private static final long SUMMARY_INTERVAL_MS = 60_000L;
    private static final int SUMMARY_COUNT = 128;
    private String previous;
    private int repeats;
    private long firstRepeatElapsed, lastRepeatElapsed;

    void record(String event, long elapsed, Consumer<String> write) {
        if (!event.equals(previous)) {
            flush(write);
            previous = event;
            write.accept(event);
            return;
        }
        if (repeats == 0) firstRepeatElapsed = elapsed;
        repeats++;
        lastRepeatElapsed = elapsed;
        // Event-driven only: no timer, and a continuous burst still has
        // periodic bounded checkpoints. A crash can lose the final tally.
        if (repeats >= SUMMARY_COUNT || elapsed - firstRepeatElapsed >= SUMMARY_INTERVAL_MS) {
            flush(write);
        }
    }

    void flush(Consumer<String> write) {
        if (repeats == 0) return;
        write.accept("Repeated " + repeats + " additional identical reports"
                + " firstElapsed=" + firstRepeatElapsed + "ms lastElapsed="
                + lastRepeatElapsed + "ms: " + previous);
        repeats = 0;
    }

    void reset() {
        previous = null;
        repeats = 0;
    }

    static void append(File dir, String name, int maximumBytes, String text) throws IOException {
        byte[] line = (text + "\n").getBytes(StandardCharsets.UTF_8);
        if (line.length > maximumBytes) throw new IOException("Diagnostic record exceeds log limit");
        File current = new File(dir, name + ".log");
        if (current.length() + line.length > maximumBytes) {
            File previous = new File(dir, name + ".previous.log");
            Files.move(current.toPath(), previous.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        try (FileOutputStream stream = new FileOutputStream(current, true)) {
            stream.write(line);
        }
    }
}
