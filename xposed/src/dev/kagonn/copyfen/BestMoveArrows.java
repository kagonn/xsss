package dev.kagonn.copyfen;

import android.app.Activity;
import android.content.Context;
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
 * Polls the position of the visible game, asks Stockfish for the best move and
 * draws it as an arrow on top of the board.
 */
final class BestMoveArrows {

    private static final String[] GAME_ACTIVITIES = {
            "com.splendapps.checkmate.activity.GameComputerActivity",
            "com.splendapps.checkmate.activity.GameGuestActivity",
            "com.splendapps.checkmate.activity.GameOnlineActivity",
    };

    private static final int ARROW_COLOR = 0xFF2196F3;
    private static final long FEN_POLL_MS = 150;
    private static final long SETTINGS_POLL_MS = 1000;
    private static final int CACHE_SIZE = 32;

    private static final Object LOCK = new Object();
    private static final LinkedBlockingQueue<String> REQUESTS = new LinkedBlockingQueue<>();
    private static final Map<String, String> CACHE =
            new LinkedHashMap<String, String>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_SIZE;
                }
            };

    private static volatile String currentFen;
    private static volatile String bestFen;
    private static volatile String bestMove;
    private static volatile long lastFenPoll;
    private static volatile long lastSettingsPoll;
    private static volatile boolean arrowsEnabled = true;
    private static WeakReference<View> boardRef = new WeakReference<View>(null);
    private static Thread worker;
    private static boolean drawErrorLogged;

    private BestMoveArrows() {
    }

    static void onBoardDrawn(View board, Canvas canvas) {
        Context context = board.getContext();
        if (!(context instanceof Activity)) {
            return;
        }
        Activity activity = (Activity) context;
        if (!isGameActivity(activity)) {
            return;
        }

        boardRef = new WeakReference<View>(board);

        long now = SystemClock.uptimeMillis();
        if (now - lastSettingsPoll >= SETTINGS_POLL_MS) {
            lastSettingsPoll = now;
            arrowsEnabled = Settings.arrowsEnabled(context);
        }
        if (!arrowsEnabled) {
            return;
        }

        if (now - lastFenPoll >= FEN_POLL_MS) {
            lastFenPoll = now;
            String fen = currentFenOf(activity);
            if (fen != null && !fen.equals(currentFen)) {
                currentFen = fen;
                request(context, fen);
            }
        }

        String move = bestMove;
        String fen = bestFen;
        if (move != null && fen != null && fen.equals(currentFen)) {
            draw(board, canvas, move);
        }
    }

    static void onSettingsChanged(Context context) {
        arrowsEnabled = Settings.arrowsEnabled(context);
        lastSettingsPoll = 0;
        View board = boardRef.get();
        if (board != null) {
            board.postInvalidate();
        }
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

    private static void request(Context context, String fen) {
        synchronized (LOCK) {
            String cached = CACHE.get(fen);
            if (cached != null) {
                bestFen = fen;
                bestMove = cached;
                return;
            }
            REQUESTS.clear();
            REQUESTS.offer(fen);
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
            String fen;
            try {
                fen = REQUESTS.take();
            } catch (InterruptedException e) {
                return;
            }
            try {
                if (!Settings.arrowsEnabled(appContext)) {
                    continue;
                }
                String move = StockfishEngine.get(appContext)
                        .analyze(fen, Settings.thinkMs(appContext));
                if (move == null) {
                    continue;
                }
                synchronized (LOCK) {
                    CACHE.put(fen, move);
                }
                bestFen = fen;
                bestMove = move;
                View board = boardRef.get();
                if (board != null) {
                    board.postInvalidate();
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

    private static int squareIndex(String uci, int offset) {
        char file = uci.charAt(offset);
        char rank = uci.charAt(offset + 1);
        if (file < 'a' || file > 'h' || rank < '1' || rank > '8') {
            return -1;
        }
        return (rank - '1') * 8 + (file - 'a');
    }
}
