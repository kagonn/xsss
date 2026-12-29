package dev.kagonn.copyfen;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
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
    private static volatile File file;

    private Debug() {
    }

    /** Keeps the log on disk, so it survives a closed panel or a restart. */
    static void attach(Context context) {
        if (file != null || context == null) {
            return;
        }
        try {
            File target = new File(context.getFilesDir(), "copyfen-debug.log");
            file = target;
            if (!target.exists()) {
                return;
            }
            java.util.List<String> saved = new java.util.ArrayList<String>();
            BufferedReader reader = new BufferedReader(new FileReader(target));
            String line;
            while ((line = reader.readLine()) != null) {
                saved.add(line);
            }
            reader.close();
            synchronized (LINES) {
                for (int i = Math.max(0, saved.size() - LIMIT); i < saved.size(); i++) {
                    LINES.addLast(saved.get(i));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static void log(String tag, String message) {
        String line = TIME.format(new Date()) + "  " + tag + ": " + message;
        synchronized (LINES) {
            LINES.addLast(line);
            while (LINES.size() > LIMIT) {
                LINES.removeFirst();
            }
        }
        append(line);
    }

    private static void append(String line) {
        File target = file;
        if (target == null) {
            return;
        }
        try {
            if (target.length() > 300000) {
                target.delete();
            }
            FileWriter writer = new FileWriter(target, true);
            writer.write(line);
            writer.write("\n");
            writer.close();
        } catch (Throwable ignored) {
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
        File target = file;
        if (target != null) {
            try {
                target.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    static int size() {
        synchronized (LINES) {
            return LINES.size();
        }
    }
}
