package dev.kagonn.copyfen;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import de.robv.android.xposed.XposedBridge;

/**
 * Runs the bundled Stockfish 11 binary as a child process and talks UCI to it.
 * The binary ships as lib/<abi>/libstockfish.so so the installer extracts it
 * into the module's native library directory, which is executable.
 */
final class StockfishEngine {

    private static final String MODULE_PKG = "dev.kagonn.copyfen";
    private static final String BINARY_NAME = "libstockfish.so";
    private static final String EOF = "\u0000EOF";
    private static final int START_TIMEOUT_MS = 8000;

    private static StockfishEngine instance;

    static synchronized StockfishEngine get(Context context) {
        if (instance == null) {
            instance = new StockfishEngine();
            instance.appContext = context.getApplicationContext();
        }
        return instance;
    }

    private Context appContext;
    private Process process;
    private BufferedWriter stdin;
    private final LinkedBlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private volatile boolean ready;
    private volatile String status = "belum dijalankan";
    private int appliedThreads = -1;
    private int appliedHashMb = -1;
    private volatile int lastDepth;
    private volatile long lastNodes;
    private volatile String abortKey;
    private volatile String engineName = "";
    private volatile String score = "-";
    private volatile boolean whiteToMove = true;
    private volatile String binaryPath = "";

    private StockfishEngine() {
    }

    String status() {
        String name = engineName;
        if (ready && name != null && !name.isEmpty()) {
            return status + " \u00b7 " + name;
        }
        return status;
    }

    /** Latest score from White's point of view: +1.03, -0.30, M5, -M3. */
    String score() {
        return score;
    }

    String binaryPath() {
        return binaryPath;
    }

    /** Drops the running process so the next analysis picks up a new binary. */
    void restart() {
        close();
        engineName = "";
        binaryPath = "";
        status = "belum dijalankan";
    }

    /** Describes the last finished search, e.g. "depth 14, 182345 nodes". */
    String lastInfo() {
        if (lastDepth <= 0) {
            return "-";
        }
        return "depth " + lastDepth + ", " + lastNodes + " nodes";
    }

    /** Asks the search for {@code key} to stop; used when the position changes. */
    void abortSearch(String key) {
        abortKey = key;
    }

    /** Starts the engine if needed and returns the resulting status (blocking). */
    synchronized String test() {
        ensureStarted();
        return status;
    }

    synchronized String analyze(String fen, String key, int thinkMs, int depth,
                                int threads, int hashMb) {
        if (!ensureStarted()) {
            return null;
        }
        try {
            applyOptions(threads, hashMb);
            lines.clear();
            lastDepth = 0;
            lastNodes = 0;
            if (key != null && key.equals(abortKey)) {
                abortKey = null;
            }
            whiteToMove = !fen.contains(" b ");
            score = "-";
            send("position fen " + fen);
            if (depth > 0) {
                send("go depth " + depth);
            } else {
                send("go movetime " + thinkMs);
            }
            long budget = depth > 0 ? 60000L : thinkMs + 10000L;
            long deadline = SystemClock.elapsedRealtime() + budget;
            while (true) {
                long left = deadline - SystemClock.elapsedRealtime();
                if (left <= 0) {
                    send("stop");
                    return readBestMove(2000);
                }
                if (key != null && key.equals(abortKey)) {
                    abortKey = null;
                    send("stop");
                    return readBestMove(2000);
                }
                String line = lines.poll(Math.min(left, 200L), TimeUnit.MILLISECONDS);
                if (line == null) {
                    continue;
                }
                if (line.startsWith("info depth ")) {
                    parseInfo(line);
                    continue;
                }
                if (EOF.equals(line)) {
                    status = "engine berhenti";
                    close();
                    return null;
                }
                if (line.startsWith("bestmove")) {
                    return parseBestMove(line);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
            close();
            return null;
        }
    }

    private void parseInfo(String line) {
        String[] parts = line.trim().split("\\s+");
        for (int i = 0; i + 1 < parts.length; i++) {
            try {
                if ("depth".equals(parts[i])) {
                    int depth = Integer.parseInt(parts[i + 1]);
                    if (depth > lastDepth) {
                        lastDepth = depth;
                    }
                } else if ("nodes".equals(parts[i])) {
                    lastNodes = Long.parseLong(parts[i + 1]);
                } else if ("score".equals(parts[i]) && i + 2 < parts.length) {
                    score = formatScore(parts[i + 1], Integer.parseInt(parts[i + 2]));
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private String formatScore(String kind, int value) {
        int signed = whiteToMove ? value : -value;
        if ("mate".equals(kind)) {
            return (signed > 0 ? "M" : "-M") + Math.abs(signed);
        }
        double pawns = signed / 100.0;
        return (pawns >= 0 ? "+" : "-") + String.format(Locale.US, "%.2f", Math.abs(pawns));
    }

    private void applyOptions(int threads, int hashMb) {
        boolean changed = false;
        if (threads != appliedThreads) {
            send("setoption name Threads value " + threads);
            appliedThreads = threads;
            changed = true;
        }
        if (hashMb != appliedHashMb) {
            send("setoption name Hash value " + hashMb);
            appliedHashMb = hashMb;
            changed = true;
        }
        if (changed) {
            send("isready");
            waitFor("readyok", START_TIMEOUT_MS);
        }
    }

    private String readBestMove(long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (true) {
            long left = deadline - SystemClock.elapsedRealtime();
            if (left <= 0) {
                return null;
            }
            try {
                String line = lines.poll(left, TimeUnit.MILLISECONDS);
                if (line == null) {
                    return null;
                }
                if (line.startsWith("bestmove")) {
                    return parseBestMove(line);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    private static String parseBestMove(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2 || "(none)".equals(parts[1])) {
            return null;
        }
        return parts[1];
    }

    private boolean ensureStarted() {
        if (ready && process != null) {
            return true;
        }
        close();
        status = "memulai...";
        File binary = findBinary();
        if (binary == null) {
            status = "binary Stockfish tidak ditemukan";
            return false;
        }
        XposedBridge.log("CopyFen: engine binary " + binary.getAbsolutePath()
                + " executable=" + binary.canExecute());
        if (!binary.canExecute() && !binary.setExecutable(true)) {
            status = "binary tidak bisa dieksekusi";
            return false;
        }
        try {
            ProcessBuilder builder = new ProcessBuilder(binary.getAbsolutePath());
            builder.redirectErrorStream(true);
            process = builder.start();
            stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream()));
            startReader(process.getInputStream());
            binaryPath = binary.getAbsolutePath();
            send("uci");
            if (!waitFor("uciok", START_TIMEOUT_MS)) {
                status = "tidak merespons UCI";
                close();
                return false;
            }
            send("isready");
            if (!waitFor("readyok", START_TIMEOUT_MS)) {
                status = "tidak siap";
                close();
                return false;
            }
            ready = true;
            status = "siap";
            XposedBridge.log("CopyFen: engine ready");
            return true;
        } catch (Throwable t) {
            XposedBridge.log(t);
            status = "gagal dijalankan: " + t;
            close();
            return false;
        }
    }

    private void startReader(final InputStream stream) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                BufferedReader reader = new BufferedReader(new InputStreamReader(stream));
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("id name ")) {
                            engineName = line.substring(8).trim();
                        }
                        lines.add(line);
                    }
                } catch (Throwable ignored) {
                } finally {
                    lines.add(EOF);
                }
            }
        }, "copyfen-sf-reader");
        thread.setDaemon(true);
        thread.start();
    }

    private void send(String command) {
        try {
            stdin.write(command);
            stdin.write('\n');
            stdin.flush();
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private boolean waitFor(String token, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (true) {
            long left = deadline - SystemClock.elapsedRealtime();
            if (left <= 0) {
                return false;
            }
            try {
                String line = lines.poll(left, TimeUnit.MILLISECONDS);
                if (line == null || EOF.equals(line)) {
                    return false;
                }
                if (token.equals(line)) {
                    return true;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private void close() {
        ready = false;
        try {
            if (process != null) {
                process.destroy();
            }
        } catch (Throwable ignored) {
        }
        process = null;
        stdin = null;
        appliedThreads = -1;
        appliedHashMb = -1;
        abortKey = null;
        lines.clear();
    }

    private static volatile String apkAbis;

    /** ABIs that the installed module APK really carries, read from its own zip. */
    static String apkAbis(Context context) {
        if (apkAbis != null) {
            return apkAbis;
        }
        String result = "?";
        try {
            android.content.pm.ApplicationInfo info = context.getPackageManager()
                    .getApplicationInfo(MODULE_PKG, 0);
            java.util.TreeSet<String> abis = new java.util.TreeSet<String>();
            ZipFile zip = new ZipFile(info.sourceDir);
            java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.startsWith("lib/") && name.endsWith("/" + BINARY_NAME)) {
                    String[] parts = name.split("/");
                    if (parts.length == 3) {
                        abis.add(parts[1]);
                    }
                }
            }
            zip.close();
            StringBuilder out = new StringBuilder();
            for (String abi : abis) {
                if (out.length() > 0) {
                    out.append(", ");
                }
                out.append(abi);
            }
            result = out.length() == 0 ? "tidak ada" : out.toString();
        } catch (Throwable ignored) {
        }
        apkAbis = result;
        return result;
    }

    private File findBinary() {
        File manual = findManualEngine();
        if (manual != null) {
            XposedBridge.log("CopyFen: manual engine " + manual.getAbsolutePath());
            return manual;
        }
        try {
            android.content.pm.ApplicationInfo info =
                    appContext.getPackageManager().getApplicationInfo(MODULE_PKG, 0);
            String dir = info.nativeLibraryDir;
            if (dir != null) {
                File binary = new File(dir, BINARY_NAME);
                if (binary.isFile()) {
                    return binary;
                }
            }
            return extractFromApk(info.sourceDir);
        } catch (Throwable t) {
            XposedBridge.log(t);
            return null;
        }
    }

    /**
     * Engine dropped in by the user: files/engine/stockfish or the same folder on
     * the external files dir, which MT Manager can write without root.
     */
    private File findManualEngine() {
        File[] dirs = {
                new File(appContext.getFilesDir(), "engine"),
                appContext.getExternalFilesDir(null) == null
                        ? null : new File(appContext.getExternalFilesDir(null), "engine")};
        for (File dir : dirs) {
            if (dir == null || !dir.isDirectory()) {
                continue;
            }
            File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File file : files) {
                if (!file.isFile() || file.length() < 100000) {
                    continue;
                }
                String name = file.getName().toLowerCase(Locale.ROOT);
                if (name.endsWith(".txt") || name.endsWith(".md") || name.endsWith(".apk")
                        || name.endsWith(".zip")) {
                    continue;
                }
                if (!file.canExecute() && !file.setExecutable(true, false)) {
                    continue;
                }
                return file;
            }
        }
        return null;
    }

    /** Fallback for devices that do not extract the module's native libraries. */
    private File extractFromApk(String apkPath) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(apkPath);
            for (String abi : Build.SUPPORTED_ABIS) {
                if (!"arm64-v8a".equals(abi)) {
                    continue;
                }
                ZipEntry entry = zip.getEntry("lib/" + abi + "/" + BINARY_NAME);
                if (entry == null) {
                    continue;
                }
                File target = new File(appContext.getCodeCacheDir(), "stockfish-" + abi);
                InputStream in = zip.getInputStream(entry);
                FileOutputStream out = new FileOutputStream(target);
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                in.close();
                out.close();
                target.setExecutable(true, false);
                return target;
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }
}
