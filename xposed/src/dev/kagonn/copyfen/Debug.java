package dev.kagonn.copyfen;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** In-memory event log so the flow can be read from the settings dialog. */
final class Debug {

    private static final int LIMIT = 500;
    private static final ArrayDeque<String> LINES = new ArrayDeque<String>();
    private static final SimpleDateFormat TIME =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private Debug() {
    }

    static void log(String tag, String message) {
        String line = TIME.format(new Date()) + "  " + tag + ": " + message;
        synchronized (LINES) {
            LINES.addLast(line);
            while (LINES.size() > LIMIT) {
                LINES.removeFirst();
            }
        }
    }

    static String dump(int max) {
        synchronized (LINES) {
            int skip = Math.max(0, LINES.size() - max);
            StringBuilder text = new StringBuilder();
            int index = 0;
            for (String line : LINES) {
                if (index++ < skip) {
                    continue;
                }
                text.append(line).append('\n');
            }
            return text.length() == 0 ? "(belum ada kejadian)" : text.toString();
        }
    }

    static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
    }

    static int size() {
        synchronized (LINES) {
            return LINES.size();
        }
    }
}
