package dev.kagonn.copyfen;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Tracks the position shown on a game board, asks Stockfish for the best move
 * and draws it as an arrow on top of the board.
 *
 * Positions come from two sources: the ChessBoardView.setFen hook (immediate)
 * and a throttled poll of the game FEN while drawing (fallback).
 */
final class BestMoveArrows {

    private static final String[] GAME_ACTIVITIES = {
            "com.splendapps.checkmate.activity.GameComputerActivity",
            "com.splendapps.checkmate.activity.GameGuestActivity",
            "com.splendapps.checkmate.activity.GameOnlineActivity",
            "com.splendapps.checkmate.activity.GameAnalysisActivity",
    };

    private static final int ARROW_COLOR = 0xFF2196F3;
    private static final long FEN_POLL_MS = 250;
    private static final long SETTINGS_POLL_MS = 1000;
    private static final int CACHE_SIZE = 32;
    private static final int LOG_LIMIT = 20;

    private static final Object LOCK = new Object();
    private static final LinkedBlockingQueue<Request> REQUESTS = new LinkedBlockingQueue<>();
    private static final Map<String, String> CACHE =
            new LinkedHashMap<String, String>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_SIZE;
                }
            };

    private static volatile String currentFen;
    private static volatile String currentKey;
    private static volatile String bestKey;
    private static volatile String bestMove;
    private static volatile String lastActivity = "-";
    private static volatile boolean boardHookInstalled;
    private static volatile boolean fenHookInstalled;
    private static volatile long lastFenPoll;
    private static volatile long lastSettingsPoll;
    private static volatile boolean arrowsEnabled = true;
    private static volatile boolean autoPlay;
    private static volatile String lastAppliedKey;
    private static WeakReference<View> boardRef = new WeakReference<View>(null);
    private static WeakReference<Activity> activityRef = new WeakReference<Activity>(null);
    private static volatile String runningKey;
    private static Thread worker;
    private static int logCount;
    private static boolean drawErrorLogged;

    private static final class Request {
        final String key;
        final String fen;

        Request(String key, String fen) {
            this.key = key;
            this.fen = fen;
        }
    }

    private BestMoveArrows() {
    }

    static void setHookStatus(boolean boardHook, boolean fenHook) {
        boardHookInstalled = boardHook;
        fenHookInstalled = fenHook;
    }

    static String diagnostics(Context context) {
        String arrow = bestKey != null && bestKey.equals(currentKey) ? bestMove : null;
        return "Hook papan: " + (boardHookInstalled ? "aktif" : "tidak")
                + "\nHook setFen: " + (fenHookInstalled ? "aktif" : "tidak")
                + "\nLayar: " + shortName(lastActivity)
                + "\nFEN: " + (currentFen == null ? "-" : currentFen)
                + "\nPanah: " + (arrow == null ? "-" : arrow)
                + "\nSetelan: " + (Settings.depth(context) > 0
                        ? "depth " + Settings.depth(context)
                        : Settings.thinkMs(context) + " ms")
                + ", " + Settings.threads(context) + " thread, "
                + Settings.hashMb(context) + " MB"
                + "\nAnalisa: " + StockfishEngine.get(context).lastInfo()
                + "\nEngine: " + StockfishEngine.get(context).status();
    }

    /** Called right after ChessBoardView.setFen(fen). */
    static void onBoardFenChanged(View board, String fen) {
        Activity activity = findActivity(board.getContext());
        if (activity == null) {
            return;
        }
        lastActivity = activity.getClass().getName();
        if (!isGameActivity(activity)) {
            return;
        }
        boardRef = new WeakReference<View>(board);
        activityRef = new WeakReference<Activity>(activity);
        if (!Settings.arrowsEnabled(activity) && !Settings.autoPlay(activity)) {
            return;
        }
        setPosition(activity, fen);
    }

    /** Called after ChessBoardView.dispatchDraw(canvas). */
    static void onBoardDrawn(View board, Canvas canvas) {
        Activity activity = findActivity(board.getContext());
        if (activity == null) {
            return;
        }
        lastActivity = activity.getClass().getName();
        if (!isGameActivity(activity)) {
            return;
        }
        boardRef = new WeakReference<View>(board);
        activityRef = new WeakReference<Activity>(activity);

        long now = SystemClock.uptimeMillis();
        if (now - lastSettingsPoll >= SETTINGS_POLL_MS) {
            lastSettingsPoll = now;
            arrowsEnabled = Settings.arrowsEnabled(activity);
            autoPlay = Settings.autoPlay(activity);
        }
        if (!arrowsEnabled && !autoPlay) {
            return;
        }

        if (now - lastFenPoll >= FEN_POLL_MS) {
            lastFenPoll = now;
            setPosition(activity, currentFenOf(activity));
        }

        String move = bestMove;
        String key = bestKey;
        if (move != null && key != null && key.equals(currentKey)) {
            if (arrowsEnabled) {
                draw(board, canvas, move);
            }
            maybeAutoApply(activity, move);
        }
    }

    /** Runs an analysis for the current position right away (blocking). */
    static String analyzeNow(Context context) {
        String fen = currentFen;
        String key = currentKey;
        if (fen == null || key == null) {
            return null;
        }
        String move = StockfishEngine.get(context).analyze(
                fen,
                key,
                Settings.thinkMs(context),
                Settings.depth(context),
                Settings.threads(context),
                Settings.hashMb(context));
        if (move != null) {
            synchronized (LOCK) {
                CACHE.put(key, move);
            }
            bestKey = key;
            bestMove = move;
            View board = boardRef.get();
            if (board != null) {
                board.postInvalidate();
            }
            Activity activity = activityRef.get();
            if (activity != null) {
                maybeAutoApply(activity, move);
            }
        }
        return move;
    }

    static void onSettingsChanged(Context context) {
        arrowsEnabled = Settings.arrowsEnabled(context);
        lastSettingsPoll = 0;
        synchronized (LOCK) {
            CACHE.clear();
        }
        bestKey = null;
        bestMove = null;
        lastAppliedKey = null;
        Activity activity = activityRef.get();
        if ((arrowsEnabled || Settings.autoPlay(context))
                && activity != null && currentFen != null && currentKey != null) {
            request(activity, currentKey, currentFen);
        }
        View board = boardRef.get();
        if (board != null) {
            board.postInvalidate();
        }
    }

    private static void maybeAutoApply(Activity activity, String move) {
        String key = currentKey;
        if (move == null || key == null || key.equals(lastAppliedKey)) {
            return;
        }
        if (!Settings.autoPlay(activity)) {
            return;
        }
        final View board = boardRef.get();
        if (board == null || !board.isAttachedToWindow() || !isUserTurn(board)) {
            return;
        }
        lastAppliedKey = key;
        final String uci = move;
        board.post(new Runnable() {
            @Override
            public void run() {
                applyMove(board, uci);
            }
        });
    }

    /** Plays the move through the board's own move listener, like a user drag. */
    private static void applyMove(View board, String uci) {
        try {
            int from = squareIndex(uci, 0);
            int to = squareIndex(uci, 2);
            if (from < 0 || to < 0) {
                return;
            }
            Object listener = XposedHelpers.getObjectField(board, "j");
            if (listener == null) {
                log("auto play: no move listener");
                return;
            }
            Class<?> ky3 = XposedHelpers.findClass("ky3",
                    board.getClass().getClassLoader());
            java.lang.reflect.Constructor<?> ctor = ky3.getDeclaredConstructor(int.class);
            ctor.setAccessible(true);
            Object fromSquare = ctor.newInstance(from);
            Object toSquare = ctor.newInstance(to);
            Object result = XposedHelpers.callMethod(listener, "f", fromSquare, toSquare);
            log("auto play " + uci + " -> " + result);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    /** True when the side to move belongs to the player (or both sides are local). */
    private static boolean isUserTurn(View board) {
        try {
            Object userType = XposedHelpers.getObjectField(board, "h");
            if (userType == null) {
                return true;
            }
            Class<?> type = userType.getClass();
            Object white = XposedHelpers.getStaticObjectField(type, "a");
            Object black = XposedHelpers.getStaticObjectField(type, "b");
            boolean whiteTurn = Boolean.TRUE.equals(
                    XposedHelpers.callMethod(board, "getWhiteTurn"));
            if (userType == white) {
                return whiteTurn;
            }
            if (userType == black) {
                return !whiteTurn;
            }
            return true;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void setPosition(Activity activity, String fen) {
        if (fen == null || fen.length() < 8) {
            return;
        }
        String key = positionKey(fen);
        if (key.equals(currentKey)) {
            return;
        }
        currentFen = fen;
        currentKey = key;
        request(activity, key, fen);
    }

    private static void request(Context context, String key, String fen) {
        synchronized (LOCK) {
            String cached = CACHE.get(key);
            if (cached != null) {
                bestKey = key;
                bestMove = cached;
                Activity activity = activityRef.get();
                if (activity != null) {
                    maybeAutoApply(activity, cached);
                }
                return;
            }
            String running = runningKey;
            if (running != null && !running.equals(key)) {
                StockfishEngine.get(context).abortSearch(running);
            }
            REQUESTS.clear();
            REQUESTS.offer(new Request(key, fen));
            log("queued " + key);
            if (worker == null || !worker.isAlive()) {
                final Context appContext = context.getApplicationContext();
                worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        loop(appContext);
                    }
                }, "copyfen-sf-worker");
                worker.setDaemon(true);
                worker.start();
            }
        }
    }

    private static void loop(Context appContext) {
        while (true) {
            Request request;
            try {
                request = REQUESTS.take();
            } catch (InterruptedException e) {
                return;
            }
            try {
                if (!Settings.arrowsEnabled(appContext)) {
                    continue;
                }
                runningKey = request.key;
                String move = StockfishEngine.get(appContext).analyze(
                        request.fen,
                        request.key,
                        Settings.thinkMs(appContext),
                        Settings.depth(appContext),
                        Settings.threads(appContext),
                        Settings.hashMb(appContext));
                runningKey = null;
                if (move == null) {
                    log("no move for " + request.key);
                    continue;
                }
                synchronized (LOCK) {
                    CACHE.put(request.key, move);
                }
                if (!request.key.equals(currentKey)) {
                    log("stale result " + move + " for " + request.key);
                    continue;
                }
                bestKey = request.key;
                bestMove = move;
                log("bestmove " + move + " for " + request.key);
                View board = boardRef.get();
                if (board != null) {
                    board.postInvalidate();
                }
                Activity activity = activityRef.get();
                if (activity != null) {
                    maybeAutoApply(activity, move);
                }
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
        }
    }

    private static void draw(View board, Canvas canvas, String move) {
        if (move.length() < 4) {
            return;
        }
        int from = squareIndex(move, 0);
        int to = squareIndex(move, 2);
        if (from < 0 || to < 0) {
            return;
        }
        try {
            Object[] cells = (Object[]) XposedHelpers.getObjectField(board, "o");
            if (cells == null || cells.length < 64) {
                return;
            }
            boolean flipped = Boolean.TRUE.equals(XposedHelpers.callMethod(board, "getFlip"));
            int fromIndex = flipped ? cells.length - 1 - from : from;
            int toIndex = flipped ? cells.length - 1 - to : to;
            Object fromCell = XposedHelpers.getObjectField(cells[fromIndex], "c");
            Object toCell = XposedHelpers.getObjectField(cells[toIndex], "c");
            if (fromCell == null || toCell == null) {
                return;
            }
            XposedHelpers.callMethod(board, "o", canvas, fromCell, toCell,
                    ARROW_COLOR, 0.10f, 0.35f);
        } catch (Throwable t) {
            if (!drawErrorLogged) {
                drawErrorLogged = true;
                XposedBridge.log(t);
            }
        }
    }

    static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) {
                return (Activity) current;
            }
            current = ((ContextWrapper) current).getBaseContext();
        }
        return null;
    }

    private static boolean isGameActivity(Activity activity) {
        String name = activity.getClass().getName();
        for (String gameActivity : GAME_ACTIVITIES) {
            if (gameActivity.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static String currentFenOf(Activity activity) {
        try {
            Object game = XposedHelpers.callMethod(activity, "o0");
            if (game == null) {
                return null;
            }
            Object fen = XposedHelpers.callMethod(game, "h");
            return fen instanceof String ? (String) fen : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Board, side to move, castling and en passant: ignores move counters. */
    private static String positionKey(String fen) {
        String[] parts = fen.trim().split("\\s+");
        if (parts.length >= 4) {
            return parts[0] + " " + parts[1] + " " + parts[2] + " " + parts[3];
        }
        return fen.trim();
    }

    private static String shortName(String className) {
        int dot = className.lastIndexOf('.');
        return dot >= 0 ? className.substring(dot + 1) : className;
    }

    /**
     * ChessBoardView numbers squares with a8 = 0 and h1 = 63 (see its setFen
     * and H methods), not the usual a1 = 0.
     */
    private static int squareIndex(String uci, int offset) {
        char file = uci.charAt(offset);
        char rank = uci.charAt(offset + 1);
        if (file < 'a' || file > 'h' || rank < '1' || rank > '8') {
            return -1;
        }
        return ('8' - rank) * 8 + (file - 'a');
    }

    private static void log(String message) {
        if (logCount >= LOG_LIMIT) {
            return;
        }
        logCount++;
        XposedBridge.log("CopyFen: " + message);
    }
}
