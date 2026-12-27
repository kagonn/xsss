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

    private StockfishEngine() {
    }

    String status() {
        return status;
    }

    /** Starts the engine if needed and returns the resulting status (blocking). */
    synchronized String test() {
        ensureStarted();
        return status;
    }

    synchronized String analyze(String fen, int thinkMs) {
        if (!ensureStarted()) {
            return null;
        }
        try {
            lines.clear();
            send("position fen " + fen);
            send("go movetime " + thinkMs);
            long deadline = SystemClock.elapsedRealtime() + thinkMs + 10000L;
            while (true) {
                long left = deadline - SystemClock.elapsedRealtime();
                if (left <= 0) {
                    send("stop");
                    return readBestMove(2000);
                }
                String line = lines.poll(left, TimeUnit.MILLISECONDS);
                if (line == null) {
                    send("stop");
                    return readBestMove(2000);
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
            send("uci");
            if (!waitFor("uciok", START_TIMEOUT_MS)) {
                status = "tidak merespons UCI";
                close();
                return false;
            }
            send("setoption name Threads value 1");
            send("setoption name Hash value 16");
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
        lines.clear();
    }

    private File findBinary() {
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

    /** Fallback for devices that do not extract the module's native libraries. */
    private File extractFromApk(String apkPath) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(apkPath);
            for (String abi : Build.SUPPORTED_ABIS) {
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
