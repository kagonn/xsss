package dev.kagonn.copyfen;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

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
            "com.splendapps.checkmate.activity.PuzzlesActivity",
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
    private static volatile int gameOverHooks;
    private static volatile long lastFenPoll;
    private static volatile long lastSettingsPoll;
    private static volatile boolean arrowsEnabled = true;
    private static volatile boolean autoPlay;
    private static volatile boolean autoNewGame;
    private static volatile boolean autoPuzzle;
    private static volatile boolean newGameScheduled;
    private static volatile Activity restartedFor;
    private static volatile int puzzleRetries;
    private static volatile String lastAction = "-";
    private static volatile String engineState = "-";
    private static volatile String lastResult = "-";
    private static volatile String countedGame;
    private static volatile int gameState;
    private static volatile String finishedKey;
    private static volatile int lastNotedState = Integer.MIN_VALUE;
    private static volatile long finishedAt;
    private static volatile long countedAt;
    private static volatile String lastResultFen = "-";
    private static volatile boolean heartbeatRunning;
    private static volatile long heartbeats;
    private static volatile String puzzleScheduledKey;
    private static volatile long lastPuzzleNext;
    private static volatile long lastNextScan;
    private static volatile String lastPanel = "-";
    private static volatile boolean lastDialog;
    private static volatile String restartNote = "-";
    private static volatile int drawCount;
    private static volatile long lastDrawLog;
    private static volatile String boardClass = "-";
    private static volatile boolean dialogWatchRunning;
    private static volatile Context appContext;
    private static WeakReference<Activity> lastActivityRef;
    private static final java.util.List<WeakReference<View>> extraWindows =
            java.util.Collections.synchronizedList(
                    new java.util.ArrayList<WeakReference<View>>());
    private static volatile long lastDialogRestart;
    private static volatile long lastContinue;
    private static volatile long lastWatchLog;
    private static volatile boolean overlayAnswered;
    private static volatile String playerSide = "?";
    private static volatile long lastSideLog;
    private static volatile long overlayAnswerAt;
    private static volatile long lastPing;
    private static volatile String lastSelesaiLog = "";
    private static volatile String lastAppliedKey;
    private static volatile String scheduledKey;
    private static volatile long positionSetAt;
    private static volatile java.util.Map<String, Integer> squareTable;
    private static volatile int[] cellMap;
    private static volatile String cellMapKey;
    private static volatile String cellMapName = "-";
    private static volatile ClassLoader appLoader;
    private static final String PLAYER_CLASS = "com.splendapps.checkmate.firebase.model.Player";
    private static final String[] PLAYER_HOLDERS = {"yy1", "gy1", "u12"};
    private static final int RECENT_PLAYERS = 8;

    private static final java.util.List<WeakReference<Object>> playerHolders =
            java.util.Collections.synchronizedList(new java.util.ArrayList<WeakReference<Object>>());
    private static final java.util.List<Object> recentPlayers =
            java.util.Collections.synchronizedList(new java.util.ArrayList<Object>());

    private static volatile boolean playerHooksTried;
    private static volatile boolean noPlayerLogged;
    private static volatile String lastOpponentText = "";
    private static volatile String selfUid;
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

    static void setGameOverHooks(int count) {
        gameOverHooks = count;
    }

    static void setHookStatus(boolean boardHook, boolean fenHook) {
        boardHookInstalled = boardHook;
        fenHookInstalled = fenHook;
    }

    static String diagnostics(Context context) {
        String arrow = bestKey != null && bestKey.equals(currentKey) ? bestMove : null;
        return "Hook papan: " + (boardHookInstalled ? "aktif" : "tidak")
                + "\nHook setFen: " + (fenHookInstalled ? "aktif" : "tidak")
                + "\nHook selesai: " + gameOverHooks
                + "\nLayar: " + shortName(lastActivity)
                + "\nFEN: " + (currentFen == null ? "-" : currentFen)
                + "\nPanah: " + (arrow == null ? "-" : arrow)
                + "\nSetelan: " + (Settings.depth(context) > 0
                        ? "depth " + Settings.depth(context)
                        : Settings.thinkMs(context) + " ms")
                + ", " + Settings.threads(context) + " thread, "
                + Settings.hashMb(context) + " MB"
                + "\nAuto: " + (Settings.autoPlay(context) ? "aktif" : "nonaktif")
                + "\nIkon: gear overlay"
                + "\nLib APK: " + StockfishEngine.apkAbis(context)
                + "\nSisi: " + playerSide
                + "\nGiliran: " + turnInfo()
                + "\nPeta papan: " + cellMapName
                + "\nSkor: " + StockfishEngine.get(context).score()
                + "\nStatus mesin: " + engineState
                + "\nHasil terakhir: " + lastResult
                + "\nStatistik: menang " + Settings.wins(context)
                + " \u00b7 seri " + Settings.draws(context)
                + " \u00b7 kalah " + Settings.losses(context)
                + "\nFEN akhir: " + lastResultFen
                + "\nAksi: " + lastAction
                + "\nDetak: " + heartbeats
                + "\nJeda jalan: " + Settings.minMoveMs(context) + " ms"
                + "\nAuto permainan baru: "
                + (Settings.autoNewGame(context) ? "aktif" : "nonaktif")
                + "\nSuara latar: " + (Settings.backgroundSound(context) ? "aktif" : "nonaktif")
                + "\nLatar belakang: " + (Settings.backgroundPlay(context) ? "aktif" : "nonaktif")
                + "\nPuzzle otomatis: "
                + (Settings.autoPuzzle(context) ? "aktif" : "nonaktif")
                + "\nAnalisa: " + StockfishEngine.get(context).lastInfo()
                + "\nPapan: " + boardClass + " (" + drawCount + " gambar)"
                + "\nJendela: " + decorViews().size()
                + "\nPanel: " + lastPanel
                + "\nDialog: " + (lastDialog ? "ya" : "tidak")
                + "\nRestart: " + restartNote
                + "\n" + puzzleLine()
                + "\nEngine: " + StockfishEngine.get(context).status();
    }

    private static String puzzleLine() {
        Activity activity = activityRef == null ? null : activityRef.get();
        if (activity == null
                || !activity.getClass().getName().endsWith("PuzzlesActivity")) {
            return "Puzzle: -";
        }
        int remaining = puzzleRemaining(activity);
        return "Puzzle: sisa " + (remaining < 0 ? "?" : String.valueOf(remaining))
                + ", tombol berikutnya: " + (puzzleHasNext(activity) ? "ya" : "tidak");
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
        appContext = activity.getApplicationContext();
        appLoader = board.getClass().getClassLoader();
        updateCellMap(board, fen);
        startHeartbeat();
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
        boardClass = board.getClass().getSimpleName();
        drawCount++;
        long drawNow = SystemClock.uptimeMillis();
        if (drawNow - lastDrawLog > 5000) {
            lastDrawLog = drawNow;
            Debug.log("papan", lastActivity + " gambar=" + drawCount
                    + " fen=" + (currentFen == null ? "-" : currentFen));
        }
        if (!isGameActivity(activity)) {
            maybeAutoNewGame(activity, board);
            return;
        }
        boardRef = new WeakReference<View>(board);
        activityRef = new WeakReference<Activity>(activity);
        appContext = activity.getApplicationContext();
        appLoader = board.getClass().getClassLoader();
        installPlayerHooks(appLoader);
        startHeartbeat();

        long now = SystemClock.uptimeMillis();
        if (now - lastSettingsPoll >= SETTINGS_POLL_MS) {
            lastSettingsPoll = now;
            arrowsEnabled = Settings.arrowsEnabled(activity);
            autoPlay = Settings.autoPlay(activity);
            autoNewGame = Settings.autoNewGame(activity);
            autoPuzzle = Settings.autoPuzzle(activity);
        }

        ensureOverlay(activity, board);
        maybeAutoNewGame(activity, board);
        if (!arrowsEnabled && !autoPlay && !autoPuzzle) {
            return;
        }

        if (now - lastFenPoll >= FEN_POLL_MS) {
            lastFenPoll = now;
            setPosition(activity, currentFenOf(activity));
        }

        if (autoPuzzle) {
            maybeAutoPuzzle(activity, board);
            maybeNextPuzzle(activity);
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

    private static final int OVERLAY_ID = 0x00F3F3F5;
    private static final float OVERLAY_SIZE_DP = 38f;

    /** Adds the draggable settings icon on top of the activity window. */
    private static volatile long lastOverlaySync;
    private static volatile WeakReference<Activity> currentActivityRef;
    private static volatile boolean overlaySyncRunning;
    private static volatile boolean settingsReceiverRegistered;
    private static volatile boolean pendingSettings;
    private static volatile boolean appForeground;
    private static java.lang.reflect.Method soundMethod;
    private static Object moveSound;

    /**
     * Keeps the settings icon on top of every window of the app, including the
     * game over panel and the settings dialog itself.
     */
    /** The resumed activity; the icon follows every screen, not only game boards. */
    static String lastResultText() {
        return lastResult;
    }

    static String arrowText() {
        return bestKey != null && bestKey.equals(currentKey) && bestMove != null
                ? bestMove : "-";
    }

    static String turnText() {
        return turnInfo();
    }

    /**
     * Who the player is facing. The app answers this itself: Player.isBot() is true
     * when the account id is empty, which is how its own menus decide whether to
     * offer a profile link.
     */
    static String opponentText() {
        String screen = lastActivity == null ? "" : lastActivity;
        if (screen.contains("GameComputer")) {
            return "Komputer (bot)";
        }
        return playerLabel();
    }

    private static String playerLabel() {
        Object opponent = opponentFromHolders();
        String source = "view model";
        if (opponent == null) {
            opponent = opponentFromRecent();
            source = "pemain terakhir";
        }
        if (opponent == null) {
            if (!noPlayerLogged) {
                noPlayerLogged = true;
                Debug.log("lawan", "belum ada objek pemain tertangkap");
            }
            return "-";
        }
        String name;
        String id;
        try {
            name = (String) call(opponent, "getUsername");
            id = (String) field(opponent, "id");
        } catch (Throwable t) {
            if (!noPlayerLogged) {
                noPlayerLogged = true;
                Debug.log("lawan", "baca pemain gagal: " + t);
            }
            return "-";
        }
        boolean bot = id == null || id.isEmpty();
        String text = (name == null || name.isEmpty() ? "Tanpa nama" : name)
                + (bot ? " (bot)" : " (asli)");
        if (!text.equals(lastOpponentText)) {
            lastOpponentText = text;
            Debug.log("lawan", text + " dari " + source + " di " + shortName(lastActivity));
        }
        return text;
    }

    /** Both game screens keep the two players in one view model, whichever class it is. */
    private static Object opponentFromHolders() {
        for (int i = 0; i < playerHolders.size(); i++) {
            Object holder;
            try {
                holder = playerHolders.get(i).get();
            } catch (Throwable t) {
                continue;
            }
            Object[] pair = playersIn(holder);
            if (pair == null) {
                continue;
            }
            Object opponent = opponentOf(pair[0], pair[1]);
            if (opponent != null) {
                return opponent;
            }
        }
        return null;
    }

    private static Object[] playersIn(Object holder) {
        if (holder == null) {
            return null;
        }
        java.util.List<Object> found = new java.util.ArrayList<Object>();
        Class<?> type = holder.getClass();
        while (type != null && type != Object.class) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (!field.getType().getName().endsWith(".Player")) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(holder);
                    if (value != null && !containsSame(found, value)) {
                        found.add(value);
                    }
                } catch (Throwable ignored) {
                }
            }
            type = type.getSuperclass();
        }
        if (found.size() < 2) {
            return null;
        }
        return new Object[]{found.get(0), found.get(1)};
    }

    private static boolean containsSame(java.util.List<Object> list, Object value) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == value) {
                return true;
            }
        }
        return false;
    }

    /** Last resort: the newest player object that is not our own account. */
    private static Object opponentFromRecent() {
        String uid = selfUid();
        for (int i = 0; i < recentPlayers.size(); i++) {
            Object player;
            try {
                player = recentPlayers.get(i);
            } catch (Throwable t) {
                continue;
            }
            String id = idOf(player);
            if (uid != null && uid.equals(id)) {
                continue;
            }
            return player;
        }
        return null;
    }

    private static Object opponentOf(Object first, Object second) {
        String uid = selfUid();
        String firstId = idOf(first);
        String secondId = idOf(second);
        if (uid != null) {
            if (uid.equals(firstId)) {
                return second;
            }
            if (uid.equals(secondId)) {
                return first;
            }
        }
        if (second != null) {
            return second;
        }
        return first;
    }

    private static String idOf(Object player) {
        try {
            return (String) field(player, "id");
        } catch (Throwable t) {
            return null;
        }
    }

    private static String selfUid() {
        String cached = selfUid;
        if (cached != null) {
            return cached;
        }
        try {
            Class<?> auth = Class.forName("com.google.firebase.auth.FirebaseAuth",
                    false, appLoader);
            Object instance = auth.getMethod("getInstance").invoke(null);
            Object user = call(instance, "getCurrentUser");
            Object uid = call(user, "getUid");
            if (uid instanceof String && !((String) uid).isEmpty()) {
                selfUid = (String) uid;
                return selfUid;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static void installPlayerHooks(ClassLoader loader) {
        if (playerHooksTried || loader == null) {
            return;
        }
        playerHooksTried = true;
        for (String holder : PLAYER_HOLDERS) {
            try {
                Class<?> type = XposedHelpers.findClass(holder, loader);
                XposedBridge.hookAllConstructors(type, new de.robv.android.xposed.XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        remember(playerHolders, new WeakReference<Object>(param.thisObject), 4);
                    }
                });
                Debug.log("lawan", "hook " + holder + " ok");
            } catch (Throwable t) {
                Debug.log("lawan", "hook " + holder + " gagal: " + t);
            }
        }
        try {
            Class<?> player = XposedHelpers.findClass(PLAYER_CLASS, loader);
            XposedBridge.hookAllConstructors(player, new de.robv.android.xposed.XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    remember(recentPlayers, param.thisObject, RECENT_PLAYERS);
                }
            });
            Debug.log("lawan", "hook Player ok");
        } catch (Throwable t) {
            Debug.log("lawan", "hook Player gagal: " + t);
        }
    }

    private static <T> void remember(java.util.List<T> list, T item, int max) {
        synchronized (list) {
            list.add(0, item);
            while (list.size() > max) {
                list.remove(list.size() - 1);
            }
        }
    }

    private static Object field(Object target, String name) throws Exception {
        if (target == null) {
            return null;
        }
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            try {
                java.lang.reflect.Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException missing) {
                type = type.getSuperclass();
            }
        }
        return null;
    }

    static String playerCountText() {
        return recentPlayers.size() + " pemain, " + playerHolders.size() + " penampung";
    }

    static String fenText() {
        return currentFen == null || currentFen.isEmpty() ? "-" : currentFen;
    }

    static String sideText() {
        return playerSide;
    }

    static void setCurrentActivity(Activity activity) {
        if (activity == null) {
            return;
        }
        currentActivityRef = new WeakReference<Activity>(activity);
        lastActivityRef = new WeakReference<Activity>(activity);
        Debug.attach(activity.getApplicationContext());
        appForeground = true;
        ensureSettingsReceiver(activity);
        startOverlaySync();
        if (pendingSettings) {
            pendingSettings = false;
            Settings.showDialog(activity);
        }
    }

    /**
     * The floating icon lives in the module's own process, so it asks this app to
     * open the settings with a broadcast.
     */
    private static void ensureSettingsReceiver(Context context) {
        if (settingsReceiverRegistered) {
            return;
        }
        settingsReceiverRegistered = true;
        SettingsBridge.ensureRegistered(context);
        try {
            final Context app = context.getApplicationContext();
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ignored, Intent intent) {
                    Activity activity = currentActivityRef == null
                            ? null : currentActivityRef.get();
                    if (activity != null) {
                        Settings.showDialog(activity);
                    } else {
                        pendingSettings = true;
                    }
                }
            };
            BroadcastReceiver overlayState = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ignored, Intent intent) {
                    if (intent != null) {
                        setSystemOverlayRunning(intent.getBooleanExtra("running", false));
                    }
                }
            };
            app.registerReceiver(overlayState,
                    new IntentFilter("dev.kagonn.copyfen.OVERLAY_STATE"));
            IntentFilter filter = new IntentFilter("dev.kagonn.copyfen.SHOW_SETTINGS");
            if (Build.VERSION.SDK_INT >= 33) {
                Context.class.getMethod("registerReceiver", BroadcastReceiver.class,
                                IntentFilter.class, int.class)
                        .invoke(app, receiver, filter, 2);
            } else {
                app.registerReceiver(receiver, filter);
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    static void setAppPaused(Activity activity) {
        Activity current = currentActivityRef == null ? null : currentActivityRef.get();
        if (current == null || current == activity) {
            appForeground = false;
        }
    }

    /** Plays the app's own move sound, for moves that happen in the background. */
    private static void playMoveSound(Activity activity) {
        try {
            ClassLoader loader = activity.getClass().getClassLoader();
            if (soundMethod == null || moveSound == null) {
                Class<?> base = XposedHelpers.findClass("uw", loader);
                Class<?> sound = XposedHelpers.findClass("p81", loader);
                java.lang.reflect.Method method = base.getDeclaredMethod("x0", sound);
                method.setAccessible(true);
                soundMethod = method;
                moveSound = XposedHelpers.getStaticObjectField(sound, "d");
            }
            soundMethod.invoke(activity, moveSound);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static final Runnable OVERLAY_SYNC = new Runnable() {
        @Override
        public void run() {
            Activity activity = currentActivityRef == null ? null : currentActivityRef.get();
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                try {
                    ensureOverlay(activity, boardRef.get());
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
            MAIN.postDelayed(this, 1200);
        }
    };

    private static void startOverlaySync() {
        if (overlaySyncRunning) {
            return;
        }
        overlaySyncRunning = true;
        MAIN.post(OVERLAY_SYNC);
    }

    static void ensureOverlay(final Activity activity, final View board) {
        long now = SystemClock.uptimeMillis();
        if (now - lastOverlaySync < 900) {
            return;
        }
        lastOverlaySync = now;
        ViewGroup decor = null;
        try {
            decor = (ViewGroup) activity.getWindow().getDecorView();
        } catch (Throwable ignored) {
        }
        for (View view : decorViews()) {
            if (view instanceof ViewGroup) {
                removeIcon((ViewGroup) view);
            }
        }
        if (decor != null) {
            removeIcon(decor);
        }
    }

    private static void removeIcon(ViewGroup root) {
        View icon = root.findViewById(OVERLAY_ID);
        if (icon == null) {
            return;
        }
        ViewParent parent = icon.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(icon);
        }
    }

    private static boolean isSettingsWindow(View root) {
        return containsText(root, "Pengaturan panah");
    }

    /** Windows that only report progress: our settings and the achievement badges. */
    private static boolean isIgnoredWindow(View root) {
        return isSettingsWindow(root) || containsText(root, "Lencana")
                || containsText(root, "Badge");
    }

    /** True while the module app's own floating icon answers, so ours would be a duplicate. */
    private static boolean systemOverlayActive() {
        return overlayAnswered
                && SystemClock.elapsedRealtime() - overlayAnswerAt < 15000;
    }

    static void setSystemOverlayRunning(boolean running) {
        overlayAnswered = running;
        overlayAnswerAt = SystemClock.elapsedRealtime();
        Debug.log("ikon", "ikon sistem=" + running);
    }

    /** Decor view of every window we know of: dialogs and popups included. */
    private static java.util.List<View> decorViews() {
        java.util.List<View> found = new java.util.ArrayList<View>();
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Object instance = global.getMethod("getInstance").invoke(null);
            java.lang.reflect.Field views = global.getDeclaredField("mViews");
            views.setAccessible(true);
            Object value = views.get(instance);
            if (value instanceof java.util.List) {
                for (Object root : (java.util.List<?>) value) {
                    try {
                        Object view = root.getClass().getMethod("getView").invoke(root);
                        if (view instanceof View) {
                            found.add((View) view);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        for (WeakReference<View> reference : extraWindows) {
            View view = reference.get();
            if (view != null && view.isAttachedToWindow() && !found.contains(view)) {
                found.add(view);
            }
        }
        return found;
    }

    /** Records a window the hooks saw, because the system list may be unreachable. */
    static void onWindowShown(final View decor) {
        if (decor == null) {
            return;
        }
        Debug.log("jendela", "tampil " + windowSummary(decor)
                + " (" + decorViews().size() + " jendela)");
        registerWindow(decor);
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                registerWindow(decor);
            }
        }, 400);
    }

    /** Window class plus a few labels, so the log shows which screen it is. */
    private static String windowSummary(View decor) {
        StringBuilder text = new StringBuilder(decor.getClass().getSimpleName());
        collectLabels(decor, text, 4);
        return text.toString();
    }

    private static void collectLabels(View view, StringBuilder out, int max) {
        if (out.length() > 120 || countLabels(out) >= max) {
            return;
        }
        if (view instanceof android.widget.TextView) {
            CharSequence label = ((android.widget.TextView) view).getText();
            if (label != null && label.length() > 0) {
                out.append(" \"").append(label).append('"');
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectLabels(group.getChildAt(i), out, max);
            }
        }
    }

    private static int countLabels(StringBuilder text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '"') {
                count++;
            }
        }
        return count / 2;
    }

    private static void registerWindow(View decor) {
        for (WeakReference<View> reference : extraWindows) {
            if (reference.get() == decor) {
                return;
            }
        }
        extraWindows.add(new WeakReference<View>(decor));
        if (extraWindows.size() > 12) {
            extraWindows.remove(0);
        }
    }

    /** Keeps every copy of the icon on top of panels added after it. */
    /** Moves every attached icon to the saved position. */
    private static void repositionAll(Activity activity) {
        float fractionX = Settings.overlayX(activity);
        float fractionY = Settings.overlayY(activity);
        if (fractionX < 0f || fractionY < 0f) {
            return;
        }
        for (View view : decorViews()) {
            if (!(view instanceof ViewGroup)) {
                continue;
            }
            ViewGroup root = (ViewGroup) view;
            View icon = root.findViewById(OVERLAY_ID);
            if (icon == null) {
                continue;
            }
            icon.setX(Math.max(0f,
                    Math.min(fractionX * root.getWidth(), root.getWidth() - icon.getWidth())));
            icon.setY(Math.max(0f,
                    Math.min(fractionY * root.getHeight(), root.getHeight() - icon.getHeight())));
        }
    }

    /** Places the icon once the window has a size, retrying while it is still empty. */
    private static void placeWhenReady(final Activity activity, final ViewGroup root,
                                       final View icon, final View board, final int size,
                                       final int tries) {
        icon.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (root.getWidth() <= 0 || root.getHeight() <= 0) {
                    if (tries > 0) {
                        placeWhenReady(activity, root, icon, board, size, tries - 1);
                    }
                    return;
                }
                positionOverlay(activity, root, icon, board, size);
            }
        }, 100);
    }

    private static void positionOverlay(Activity activity, ViewGroup root, View icon,
                                        View board, int size) {
        if (root == null) {
            return;
        }
        // Panels are added to the same window after the icon, so lift it again.
        icon.bringToFront();
        int width = root.getWidth();
        int height = root.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        float density = activity.getResources().getDisplayMetrics().density;
        float x = Settings.overlayX(activity) * width;
        float y = Settings.overlayY(activity) * height;
        if (Settings.overlayX(activity) < 0f || Settings.overlayY(activity) < 0f) {
            if (board != null && board.getWidth() > 0) {
                int[] boardLocation = new int[2];
                int[] rootLocation = new int[2];
                board.getLocationOnScreen(boardLocation);
                root.getLocationOnScreen(rootLocation);
                x = boardLocation[0] - rootLocation[0] + board.getWidth() - size - 6f * density;
                y = boardLocation[1] - rootLocation[1] + 6f * density;
            } else {
                x = width - size - 6f * density;
                y = 6f * density;
            }
        }
        icon.setX(Math.max(0f, Math.min(x, width - size)));
        icon.setY(Math.max(0f, Math.min(y, height - size)));
    }

    /**
     * Calls an app method with plain reflection. XposedHelpers.callMethod runs
     * from the boot class loader and throws NoClassDefFoundError when the
     * method returns an app class such as t00 or nz1.
     */
    private static Object call(Object target, String name, Object... args) throws Exception {
        if (target == null) {
            return null;
        }
        Class<?> type = target.getClass();
        while (type != null && type != Object.class) {
            for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals(name)
                        || method.getParameterTypes().length != args.length) {
                    continue;
                }
                if (!fits(method.getParameterTypes(), args)) {
                    continue;
                }
                method.setAccessible(true);
                return method.invoke(target, args);
            }
            type = type.getSuperclass();
        }
        throw new NoSuchMethodException(name);
    }

    private static boolean fits(Class<?>[] types, Object[] args) {
        for (int i = 0; i < types.length; i++) {
            Class<?> type = types[i];
            Object arg = args[i];
            if (arg == null) {
                if (type.isPrimitive()) {
                    return false;
                }
                continue;
            }
            if (type.isPrimitive()) {
                if (type == int.class && !(arg instanceof Integer)) return false;
                if (type == boolean.class && !(arg instanceof Boolean)) return false;
                if (type == long.class && !(arg instanceof Long)) return false;
                if (type == char.class && !(arg instanceof Character)) return false;
                if (type == float.class && !(arg instanceof Float)) return false;
                if (type == double.class && !(arg instanceof Double)) return false;
                if (type == byte.class && !(arg instanceof Byte)) return false;
                if (type == short.class && !(arg instanceof Short)) return false;
            } else if (!type.isInstance(arg)) {
                return false;
            }
        }
        return true;
    }

    /** The live engine of an activity, with fallbacks for odd activities. */
    private static Object engineOf(Activity activity) {
        Object controller = controllerOf(activity);
        if (controller != null) {
            try {
                Object game = XposedHelpers.getObjectField(controller, "d");
                if (game != null) {
                    Object engine = XposedHelpers.getObjectField(game, "j");
                    if (engine != null) {
                        return engine;
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                Object engine = call(controller, "g");
                if (engine != null) {
                    return engine;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            return call(activity, "o0");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void note(String action) {
        lastAction = action;
        Debug.log("aksi", action);
    }

    private static final long HEARTBEAT_MS = 500;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final Runnable HEARTBEAT = new Runnable() {
        @Override
        public void run() {
            heartbeatRunning = false;
            Activity activity = activityRef.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            View board = boardRef.get();
            if (board != null && board.isAttachedToWindow()) {
                try {
                    tick(activity, board);
                } catch (Throwable t) {
                    XposedBridge.log(t);
                }
            }
            startHeartbeat();
        }
    };

    private static void startHeartbeat() {
        if (heartbeatRunning) {
            return;
        }
        heartbeatRunning = true;
        MAIN.postDelayed(HEARTBEAT, HEARTBEAT_MS);
    }

    /** True while the board still shows the position of a finished game. */
    private static boolean gameFinished() {
        if (gameState == 0) {
            return false;
        }
        String key = currentKey;
        if (key != null && finishedKey != null) {
            return key.equals(finishedKey);
        }
        return SystemClock.elapsedRealtime() - finishedAt < 3000;
    }

    /** Called by the game-over hooks of the app, the most reliable signal. */
    static void onGameOver(Activity activity) {
        if (activity == null) {
            return;
        }
        String name = activity.getClass().getName();
        if (!name.endsWith("GameComputerActivity") && !name.endsWith("GameGuestActivity")
                && !name.endsWith("GameOnlineActivity")) {
            gameState = 0;
            finishedKey = null;
            return;
        }
        gameState = 1;
        finishedKey = currentKey;
        finishedAt = SystemClock.elapsedRealtime();
        note("selesai (app)");
        if (Settings.autoNewGame(activity)) {
            scheduleRestart(activity);
        }
    }

    private static volatile int restartAttempts;
    private static volatile boolean continueWatching;

    private static void scheduleRestart(final Activity activity) {
        if (newGameScheduled || activity == restartedFor) {
            return;
        }
        newGameScheduled = true;
        restartedFor = activity;
        restartAttempts = 0;
        long delay = Settings.newGameDelayMs(activity);
        note("baru: mulai dalam " + delay + " ms");
        restartNote = "menunggu " + delay + " ms";
        Runnable restart = new Runnable() {
            @Override
            public void run() {
                boolean done = tryRestart(activity);
                restartAttempts++;
                if (!done && restartAttempts < 20) {
                    MAIN.postDelayed(this, 500);
                    return;
                }
                if (!done) {
                    note("permainan baru gagal");
                    restartNote = "gagal";
                } else {
                    restartNote = "ok";
                }
                newGameScheduled = false;
            }
        };
        MAIN.postDelayed(restart, delay);
    }

    private static final String[] CONTINUE_LABELS = {"Lanjutkan", "Teruskan", "Continue"};
    private static final String[] RESTART_LABELS = {"Permainan Baru", "Main Ulang"};
    private static final String[] NEXT_PUZZLE_LABELS = {
            "Berikutnya", "Selanjutnya", "Teka-teki berikutnya", "Puzzle berikutnya", "Next"};

    /** Restarts through the activity method, else through the app's own buttons. */
    private static boolean tryRestart(Activity activity) {
        captureResultPanel();
        Debug.log("restart", "percobaan " + (restartAttempts + 1) + " layar="
                + activity.getClass().getSimpleName()
                + " jendela=" + decorViews().size());
        Activity current = currentActivity();
        if (current != null && current != activity) {
            note("baru: layar pindah");
            return true;
        }
        if (clickRestartAnyWindow()) {
            note("tombol permainan baru");
            armContinueWatchdog();
            return true;
        }
        String name = activity.getClass().getName();
        boolean game = name.endsWith("GameComputerActivity")
                || name.endsWith("GameGuestActivity")
                || name.endsWith("GameOnlineActivity");
        if (game && restartAttempts >= 6) {
            try {
                call(activity, "u");
                note("permainan baru dijalankan");
                armContinueWatchdog();
                return true;
            } catch (Throwable t) {
                note("baru: u " + t.getClass().getSimpleName());
            }
        }
        return false;
    }

    /** The app asks to continue after a restart; press that button too. */
    private static void armContinueWatchdog() {
        if (continueWatching) {
            return;
        }
        continueWatching = true;
        MAIN.post(new ContinueTask());
    }

    private static final class ContinueTask implements Runnable {
        private int attempts;
        private long lastClick;

        @Override
        public void run() {
            if (!continueWatching) {
                return;
            }
            attempts++;
            long now = SystemClock.uptimeMillis();
            if (now - lastClick >= 800) {
                for (String label : CONTINUE_LABELS) {
                    if (clickTextInAllWindows(label)) {
                        note("lanjutkan: " + label);
                        lastClick = now;
                        break;
                    }
                }
            }
            if (attempts >= 75) {
                continueWatching = false;
                return;
            }
            MAIN.postDelayed(this, 400);
        }
    }

    /** Result of the finished game, from the state: 1 white wins, -1 black wins, 99 draw. */
    private static void recordResult(View board, int state) {
        lastResultFen = currentFen == null ? "-" : currentFen;
        Boolean userIsWhite = userIsWhite(board);
        if (state == 99) {
            lastResult = "Seri";
        } else if (state == 1) {
            if (userIsWhite == null) {
                lastResult = "Putih menang (skakmat)";
            } else if (userIsWhite) {
                lastResult = "Menang (skakmat)";
            } else {
                lastResult = "Kalah (skakmat)";
            }
        } else if (state != -1) {
            lastResult = "selesai (" + state + ")";
        }
        countResult(board, state, userIsWhite);
    }

    /** True the first time a position is counted, so a game is never counted twice. */
    private static boolean markCounted() {
        String key = currentFen == null ? "-" : currentFen;
        long now = SystemClock.elapsedRealtime();
        if (key.equals(countedGame) && now - countedAt < 20000) {
            return false;
        }
        countedGame = key;
        countedAt = now;
        return true;
    }

    /** Adds the finished game to the win/draw/loss totals once per game. */
    private static void countResult(View board, int state, Boolean userIsWhite) {
        if (!markCounted()) {
            return;
        }
        Context context = board.getContext();
        if (context == null) {
            return;
        }
        if (state == 99) {
            Settings.recordDraw(context);
        } else if (state == 1 && userIsWhite != null) {
            if ((state == 1) == userIsWhite) {
                Settings.recordWin(context);
            } else {
                Settings.recordLoss(context);
            }
        }
    }

    /** Counts a finished game from the wording of the result panel. */
    private static void countPanelResult(View board, String text) {
        Context context = board.getContext();
        if (context != null) {
            countPanelResult(context, text);
        }
    }

    private static void countPanelResult(Context context, String text) {
        if (text == null || context == null || !markCounted()) {
            return;
        }
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("kalah") || lower.contains("lose")) {
            Settings.recordLoss(context);
        } else if (lower.contains("menang") || lower.contains("win")) {
            Settings.recordWin(context);
        } else if (lower.contains("seri") || lower.contains("remis")
                || lower.contains("draw") || lower.contains("stalemate")
                || lower.contains("meninggalkan") || lower.contains("abandon")) {
            Settings.recordDraw(context);
        }
    }

    /** Colour the user plays in the current game, null when it cannot be read. */
    private static Boolean userIsWhite(View board) {
        try {
            Object userType = XposedHelpers.getObjectField(board, "h");
            if (userType == null) {
                return null;
            }
            Class<?> type = userType.getClass();
            Object white = XposedHelpers.getStaticObjectField(type, "a");
            Object black = XposedHelpers.getStaticObjectField(type, "b");
            if (userType == white) {
                return Boolean.TRUE;
            }
            if (userType == black) {
                return Boolean.FALSE;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Takes the wording of the result panel, which knows resigns and time outs. */
    private static void captureResultPanel() {
        String text = findResultText();
        if (text != null) {
            lastResult = text;
        }
    }

    /** Result panel wording, ignoring the module's own dialog and statistics. */
    private static boolean isResultPanel(String text) {
        if (text == null || text.length() > 60) {
            return false;
        }
        String lower = text.toLowerCase(java.util.Locale.ROOT).trim();
        if (lower.contains("statistik") || lower.contains("hasil terakhir")
                || lower.contains("\u00b7") || lower.contains("lencana")
                || lower.contains("badge") || lower.contains(":")) {
            return false;
        }
        if ((lower.startsWith("permainan ") || lower.startsWith("hasil "))
                && !lower.contains("selesai") && !lower.contains("berakhir")
                && !lower.contains("usai")) {
            return false;
        }
        return lower.startsWith("anda ") || lower.startsWith("kamu ")
                || lower.startsWith("permainan ") || lower.startsWith("hasil ")
                || lower.contains("karena ") || lower.equals("seri")
                || lower.equals("remis") || lower.equals("draw")
                || lower.startsWith("skakmat") || lower.contains("waktu habis")
                || lower.contains("kehabisan waktu");
    }

    /** Windows of the app only, so our own settings dialog cannot be mistaken for one. */
    private static java.util.List<View> appWindows() {
        java.util.List<View> windows = new java.util.ArrayList<View>();
        for (View view : decorViews()) {
            if (!isIgnoredWindow(view) && view.isShown()) {
                windows.add(view);
            }
        }
        Activity current = currentActivityRef == null ? null : currentActivityRef.get();
        if (current != null) {
            try {
                View decor = current.getWindow().getDecorView();
                if (!windows.contains(decor) && !isIgnoredWindow(decor)) {
                    windows.add(decor);
                }
            } catch (Throwable ignored) {
            }
        }
        return windows;
    }

    private static String findResultText() {
        String best = null;
        for (View view : appWindows()) {
            String found = findResultText(view);
            if (found != null) {
                if (found.toLowerCase().contains("anda")) {
                    return found;
                }
                if (best == null) {
                    best = found;
                }
            }
        }
        return best;
    }

    private static String findResultText(View root) {
        if (root == null) {
            return null;
        }
        if (root instanceof android.widget.TextView) {
            CharSequence label = ((android.widget.TextView) root).getText();
            String text = label == null ? "" : label.toString().trim();
            if (!text.isEmpty() && text.length() <= 80) {
                String lower = text.toLowerCase();
                if (lower.contains("menang") || lower.contains("kalah")
                        || lower.contains("seri") || lower.contains("remis")
                        || lower.contains("draw") || lower.contains("win")
                        || lower.contains("lose") || lower.contains("skakmat")
                        || lower.contains("waktu habis") || lower.contains("kehabisan waktu")
                        || lower.contains("stalemate") || lower.contains("menyerah")
                        || lower.contains("resign") || lower.contains("time out")
                        || lower.contains("meninggalkan") || lower.contains("abandon")) {
                    return text;
                }
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                String found = findResultText(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean clickTextInAllWindows(String text) {
        for (View view : appWindows()) {
            if (clickText(view, text)) {
                return true;
            }
        }
        return false;
    }

    /** Looks for a button with the given label in every window of the app. */
    private static boolean clickTextEverywhere(Activity activity, String text) {
        try {
            if (clickText(activity.getWindow().getDecorView(), text)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return clickTextInAllWindows(text);
    }

    private static void tick(Activity activity, View board) {
        heartbeats++;
        if (continueWatching && activity != restartedFor) {
            continueWatching = false;
            note("permainan baru siap");
        }
        arrowsEnabled = Settings.arrowsEnabled(activity);
        autoPlay = Settings.autoPlay(activity);
        autoNewGame = Settings.autoNewGame(activity);
        autoPuzzle = Settings.autoPuzzle(activity);
        if (arrowsEnabled || autoPlay || autoPuzzle) {
            setPosition(activity, currentFenOf(activity));
        }
        ensureOverlay(activity, board);
        maybeAutoNewGame(activity, board);
        if (autoPuzzle) {
            maybeAutoPuzzle(activity, board);
            maybeNextPuzzle(activity);
        }
        String move = bestMove;
        String key = bestKey;
        if (move != null && key != null && key.equals(currentKey)) {
            maybeAutoApply(activity, move);
        }
    }

    private static boolean containsText(View root, String text) {
        if (root == null) {
            return false;
        }
        if (root instanceof android.widget.TextView) {
            CharSequence label = ((android.widget.TextView) root).getText();
            if (label != null && label.toString().contains(text)) {
                return true;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsText(group.getChildAt(i), text)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean clickText(View root, String text) {
        if (root == null) {
            return false;
        }
        if (root instanceof android.widget.TextView) {
            CharSequence label = ((android.widget.TextView) root).getText();
            if (label != null && text.equalsIgnoreCase(label.toString().trim())
                    && root.isShown() && root.isEnabled()) {
                View target = root;
                while (target != null) {
                    if (target.isClickable()) {
                        return target.performClick();
                    }
                    android.view.ViewParent parent = target.getParent();
                    target = parent instanceof View ? (View) parent : null;
                }
                if (tapCenter(root)) {
                    return true;
                }
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (clickText(group.getChildAt(i), text)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void maybeAutoNewGame(Activity activity, View board) {
        String name = activity.getClass().getName();
        boolean game = name.endsWith("GameComputerActivity") || name.endsWith("GameGuestActivity")
                || name.endsWith("GameOnlineActivity");
        boolean online = game || name.endsWith("MainActivity");
        if (!online) {
            gameState = 0;
            finishedKey = null;
            return;
        }
        String panel = findResultText();
        boolean dialog = gameOverDialog(activity);
        lastPanel = panel == null ? "-" : panel;
        lastDialog = dialog;
        String selesai = "panel=" + panel + " dialog=" + dialog + " layar=" + name;
        if ((panel != null || dialog) && !selesai.equals(lastSelesaiLog)) {
            lastSelesaiLog = selesai;
            Debug.log("selesai", selesai);
        }
        if (isResultPanel(panel) || (!game && dialog)) {
            note(panel == null ? "selesai (dialog)" : "selesai (panel): " + panel);
            gameState = 1;
            finishedKey = currentKey;
            finishedAt = SystemClock.elapsedRealtime();
            if (panel != null) {
                lastResult = panel;
                countPanelResult(board, panel);
            }
            if (Settings.autoNewGame(activity)) {
                scheduleRestart(activity);
            }
            return;
        }
        if (!game) {
            // Online games live in a long lived activity, so the "already restarted"
            // guard has to be released once the dialog is gone.
            if (!dialog && !newGameScheduled) {
                restartedFor = null;
            }
            return;
        }
        Object engine;
        try {
            engine = engineOf(activity);
        } catch (Throwable t) {
            engineState = "gagal";
            note("baru: engine " + t);
            return;
        }
        if (engine == null) {
            engineState = "tanpa engine";
            note("baru: engine kosong");
            return;
        }
        int state;
        try {
            state = ((Number) XposedHelpers.callMethod(engine, "v")).intValue();
        } catch (Throwable t) {
            note("baru: v " + t);
            try {
                XposedHelpers.callMethod(engine, "b");
                int legal = XposedHelpers.getIntField(engine, "c");
                note("baru: legal=" + legal);
                state = legal == 0 ? 99 : 0;
            } catch (Throwable second) {
                engineState = "gagal";
                note("baru: c " + second);
                return;
            }
        }
        gameState = state;
        engineState = String.valueOf(state);
        if (state == 0) {
            finishedKey = null;
            newGameScheduled = false;
            restartedFor = null;
            return;
        }
        finishedKey = currentKey;
        finishedAt = SystemClock.elapsedRealtime();
        if (state != lastNotedState) {
            lastNotedState = state;
            note("status=" + state);
        }
        recordResult(board, state);
        if (Settings.autoNewGame(activity)) {
            scheduleRestart(activity);
        }
    }

    private static void maybeAutoPuzzle(Activity activity, View board) {
        if (!activity.getClass().getName().endsWith("PuzzlesActivity")) {
            return;
        }
        final String key = currentKey;
        if (key == null) {
            note("puzzle: FEN belum ada");
            return;
        }
        if (key.equals(puzzleScheduledKey)) {
            return;
        }
        puzzleScheduledKey = key;
        puzzleRetries = 0;
        final Activity target = activity;
        final View targetBoard = board;
        long delay = Settings.minMoveMs(activity);
        board.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (puzzleSolved(target) || puzzleHasNext(target)) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastPuzzleNext > 1500) {
                        lastPuzzleNext = now;
                        clickPuzzleNext(target);
                    }
                    return;
                }
                if (!key.equals(currentKey)) {
                    return;
                }
                String uci = puzzleSolution(target);
                if (uci == null) {
                    puzzleScheduledKey = null;
                    if (puzzleRetries < 6) {
                        puzzleRetries++;
                        targetBoard.postDelayed(this, 700);
                    }
                    return;
                }
                puzzleRetries = 0;
                applyMove(targetBoard, uci);
                note("puzzle: " + uci);
            }
        }, delay);
    }

    /** Solution moves left in the current puzzle, -1 when it cannot be read. */
    private static int puzzleRemaining(Activity activity) {
        try {
            Object live = XposedHelpers.getObjectField(activity, "e0");
            Object state = live == null ? null : XposedHelpers.callMethod(live, "getValue");
            if (state == null) {
                return -1;
            }
            Object solution = XposedHelpers.getObjectField(state, "m");
            if (solution == null) {
                return -1;
            }
            Object moves = XposedHelpers.getObjectField(solution, "b");
            if (!(moves instanceof java.util.List)) {
                return -1;
            }
            int index = XposedHelpers.getIntField(state, "l");
            return Math.max(0, ((java.util.List<?>) moves).size() - index);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** True when every solution move of the puzzle has been played. */
    private static boolean puzzleSolved(Activity activity) {
        return puzzleRemaining(activity) == 0;
    }

    /** Taps the app's next-puzzle button as soon as it shows up. */
    private static void maybeNextPuzzle(Activity activity) {
        if (!activity.getClass().getName().endsWith("PuzzlesActivity")) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastNextScan < 400) {
            return;
        }
        lastNextScan = now;
        if (now - lastPuzzleNext < 1500 || !puzzleHasNext(activity)) {
            return;
        }
        lastPuzzleNext = now;
        clickPuzzleNext(activity);
    }

    /** The activity on screen right now, falling back to the one the icon was built with. */
    private static Activity currentActivity() {
        Activity activity = currentActivityRef == null ? null : currentActivityRef.get();
        if (activity == null || activity.isFinishing()) {
            activity = lastActivityRef == null ? null : lastActivityRef.get();
        }
        return activity;
    }

    /** Application context of the host app, cached because the watcher has no activity. */
    private static Context hostContext() {
        Context context = appContext;
        if (context != null) {
            return context;
        }
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object application = activityThread.getMethod("currentApplication").invoke(null);
            if (application instanceof Context) {
                appContext = (Context) application;
                return appContext;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void pingModuleApp() {
        Context app = hostContext();
        if (app == null) {
            return;
        }
        Intent ping = new Intent("dev.kagonn.copyfen.PING");
        ping.setPackage("dev.kagonn.copyfen");
        ping.putExtra("token", "copyfen-3.14");
        app.sendBroadcast(ping);
    }

    static void startDialogWatch() {
        if (dialogWatchRunning) {
            return;
        }
        dialogWatchRunning = true;
        MAIN.postDelayed(DIALOG_WATCH, 1200);
    }

    private static final Runnable DIALOG_WATCH = new Runnable() {
        @Override
        public void run() {
            try {
                long now = SystemClock.elapsedRealtime();
                if (now - lastPing > 10000) {
                    lastPing = now;
                    pingModuleApp();
                }
                if (now - lastWatchLog > 10000) {
                    lastWatchLog = now;
                    Debug.log("pantau", "layar=" + lastActivity + " jendela="
                            + decorViews().size() + " gambar=" + drawCount
                            + " dialog=" + lastDialog + " panel=" + lastPanel);
                }
                watchResultDialog();
                watchModePicker();
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
            MAIN.postDelayed(this, 700);
        }
    };

    /** Starts a new game whenever an end-of-game dialog is on screen, from any window. */
    private static void watchResultDialog() {
        Context app = hostContext();
        if (app == null || !Settings.autoNewGame(app)) {
            return;
        }
        boolean dialog = gameOverDialogAnyWindow();
        lastDialog = dialog;
        if (!dialog) {
            return;
        }
        String panel = findResultText();
        lastPanel = panel == null ? "-" : panel;
        long now = SystemClock.elapsedRealtime();
        if (now - lastDialogRestart < 4000) {
            return;
        }
        lastDialogRestart = now;
        gameState = 1;
        finishedKey = currentKey;
        finishedAt = now;
        if (panel != null) {
            lastResult = panel;
            countPanelResult(app, panel);
        }
        boolean clicked = clickRestartAnyWindow();
        restartNote = clicked ? "dialog" : "tombol tidak ada";
        note(clicked ? "baru: dialog" : "baru: tombol tidak ada");
    }

    /** Presses Lanjutkan on the mode picker so a new match really starts. */
    private static void watchModePicker() {
        Context app = hostContext();
        if (app == null || !Settings.autoNewGame(app)) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastContinue < 4000) {
            return;
        }
        if (!findTextInAllWindows("Pilih Mode Permainan")) {
            return;
        }
        if (clickTextInAllWindows("Lanjutkan")) {
            lastContinue = now;
            note("lanjut: mode");
        }
    }

    private static boolean gameOverDialogAnyWindow() {
        for (String label : RESTART_LABELS) {
            if (findTextInAllWindows(label)) {
                return true;
            }
        }
        return false;
    }

    private static boolean clickRestartAnyWindow() {
        for (View window : appWindows()) {
            for (String label : RESTART_LABELS) {
                View label_ = findText(window, label);
                if (label_ != null) {
                    press(label_, label);
                    return true;
                }
            }
        }
        for (View window : appWindows()) {
            for (String label : RESTART_LABELS) {
                if (clickTextContaining(window, label)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Touches the button like a finger would, because performClick alone often does nothing. */
    private static void press(View view, String label) {
        Debug.log("klik", label + " (" + view.getClass().getSimpleName() + ")");
        View target = view;
        while (target != null && !target.isClickable()) {
            ViewParent parent = target.getParent();
            target = parent instanceof View ? (View) parent : null;
        }
        if (target != null) {
            target.performClick();
        }
        tapCenter(view);
    }

    private static View findText(View root, String text) {
        if (root == null) {
            return null;
        }
        if (root instanceof android.widget.TextView) {
            CharSequence label = ((android.widget.TextView) root).getText();
            if (label != null && text.equalsIgnoreCase(label.toString().trim())
                    && root.isShown() && root.isEnabled()) {
                return root;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** True when the end-of-game dialog with its restart buttons is on screen. */
    private static boolean gameOverDialog(Activity activity) {
        for (String label : RESTART_LABELS) {
            try {
                if (findTextContaining(activity.getWindow().getDecorView(), label)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
            if (findTextInAllWindows(label)) {
                return true;
            }
        }
        return false;
    }

    /** True when the app shows the button that loads the next puzzle. */
    private static boolean puzzleHasNext(Activity activity) {
        for (String label : NEXT_PUZZLE_LABELS) {
            try {
                if (findTextContaining(activity.getWindow().getDecorView(), label)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
            if (findTextInAllWindows(label)) {
                return true;
            }
        }
        return false;
    }

    private static void clickPuzzleNext(Activity activity) {
        for (String label : NEXT_PUZZLE_LABELS) {
            try {
                if (clickTextContaining(activity.getWindow().getDecorView(), label)) {
                    note("puzzle: " + label);
                    return;
                }
            } catch (Throwable ignored) {
            }
            if (clickTextInAllWindowsContaining(label)) {
                note("puzzle: " + label);
                return;
            }
        }
    }

    /** Sends a touch down/up pair to the middle of a view, for labels without a listener. */
    private static boolean tapCenter(View view) {
        if (view.getWidth() <= 0 || view.getHeight() <= 0) {
            return false;
        }
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        float x = location[0] + view.getWidth() / 2f;
        float y = location[1] + view.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0);
        boolean handled;
        try {
            handled = view.dispatchTouchEvent(down) | view.dispatchTouchEvent(up);
        } catch (Throwable t) {
            handled = false;
        }
        down.recycle();
        up.recycle();
        return handled;
    }

    /** Dialog windows only, never the activity window and never our own dialog. */
    private static java.util.List<View> dialogWindows() {
        java.util.List<View> windows = new java.util.ArrayList<View>();
        for (View view : decorViews()) {
            if (!isIgnoredWindow(view) && view.isShown()) {
                windows.add(view);
            }
        }
        return windows;
    }

    private static boolean findTextInAllWindows(String needle) {
        for (View view : dialogWindows()) {
            if (findTextContaining(view, needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean clickTextInAllWindowsContaining(String needle) {
        for (View view : appWindows()) {
            if (clickTextContaining(view, needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean findTextContaining(View root, String needle) {
        if (root == null) {
            return false;
        }
        if (root instanceof android.widget.TextView) {
            CharSequence label = ((android.widget.TextView) root).getText();
            String text = label == null ? "" : label.toString().trim();
            if (!text.isEmpty() && root.isShown()
                    && text.toLowerCase().contains(needle.toLowerCase())) {
                return true;
            }
        }
        CharSequence description = root.getContentDescription();
        if (description != null && root.isShown()
                && description.toString().toLowerCase().contains(needle.toLowerCase())) {
            return true;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (findTextContaining(group.getChildAt(i), needle)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean clickTextContaining(View root, String needle) {
        if (clickTextContainingInner(root, needle)) {
            Debug.log("klik", needle);
            return true;
        }
        return false;
    }

    private static boolean clickTextContainingInner(View root, String needle) {
        if (root == null) {
            return false;
        }
        if (root instanceof android.widget.TextView) {
            CharSequence label = ((android.widget.TextView) root).getText();
            String text = label == null ? "" : label.toString().trim();
            if (!text.isEmpty() && root.isShown() && root.isEnabled()
                    && text.toLowerCase().contains(needle.toLowerCase())) {
                View target = root;
                while (target != null) {
                    if (target.isClickable()) {
                        return target.performClick();
                    }
                    android.view.ViewParent parent = target.getParent();
                    target = parent instanceof View ? (View) parent : null;
                }
                if (tapCenter(root)) {
                    return true;
                }
            }
        }
        CharSequence description = root.getContentDescription();
        if (description != null && root.isShown() && root.isEnabled()
                && description.toString().toLowerCase().contains(needle.toLowerCase())) {
            return root.performClick() || tapCenter(root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (clickTextContaining(group.getChildAt(i), needle)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Next solution move of the puzzle shown in a PuzzlesActivity, as UCI. */
    private static String puzzleSolution(Activity activity) {
        try {
            Object live = XposedHelpers.getObjectField(activity, "e0");
            Object state = live == null ? null : XposedHelpers.callMethod(live, "getValue");
            if (state == null) {
                note("puzzle: state kosong");
                return null;
            }
            Object solution = XposedHelpers.getObjectField(state, "m");
            if (solution == null) {
                note("puzzle: tanpa solusi");
                return null;
            }
            Object moves = XposedHelpers.getObjectField(solution, "b");
            int index = XposedHelpers.getIntField(state, "l");
            if (!(moves instanceof java.util.List)) {
                return null;
            }
            java.util.List<?> list = (java.util.List<?>) moves;
            if (index < 0 || index >= list.size()) {
                note("puzzle: selesai");
                return null;
            }
            Object uci = list.get(index);
            return uci instanceof String ? (String) uci : null;
        } catch (Throwable t) {
            note("puzzle: " + t);
            return null;
        }
    }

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
        if (move == null || key == null || key.equals(lastAppliedKey) || gameFinished()) {
            return;
        }
        if (!Settings.autoPlay(activity)) {
            return;
        }
        final View board = boardRef.get();
        if (board == null || !board.isAttachedToWindow()) {
            return;
        }
        int turn = turnState(board);
        if (turn == TURN_THEIRS) {
            return;
        }
        if (turn == TURN_UNKNOWN && isOnline(activity)) {
            long now = SystemClock.uptimeMillis();
            if (now - lastSideLog > 15000) {
                lastSideLog = now;
                Debug.log("auto", "sisi tidak diketahui, tidak jalan");
            }
            return;
        }
        if (key.equals(scheduledKey)) {
            return;
        }
        final String uci = move;
        long wait = Settings.minMoveMs(activity)
                - (SystemClock.uptimeMillis() - positionSetAt);
        if (wait <= 0) {
            lastAppliedKey = key;
            board.post(new Runnable() {
                @Override
                public void run() {
                    applyMove(board, uci);
                }
            });
            return;
        }
        scheduledKey = key;
        log("auto play in " + wait + " ms: " + uci);
        board.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!key.equals(currentKey) || key.equals(lastAppliedKey)) {
                    return;
                }
                if (!Settings.autoPlay(board.getContext()) || gameFinished()) {
                    return;
                }
                if (turnState(board) == TURN_THEIRS) {
                    return;
                }
                lastAppliedKey = key;
                applyMove(board, uci);
            }
        }, wait);
    }

    /**
     * Index of a square in the engine's own table (zz.k), which is what the
     * board hands to the game controller. It is not the same as the index used
     * for drawing.
     */
    private static int engineIndex(String uci, int offset) {
        char file = uci.charAt(offset);
        char rank = uci.charAt(offset + 1);
        if (file < 'a' || file > 'h' || rank < '1' || rank > '8') {
            return -1;
        }
        java.util.Map<String, Integer> table = squareTable();
        Integer index = table.get("" + file + rank);
        if (index != null) {
            return index;
        }
        return ('8' - rank) * 8 + (file - 'a');
    }

    private static java.util.Map<String, Integer> squareTable() {
        java.util.Map<String, Integer> table = squareTable;
        if (table != null) {
            return table;
        }
        table = new java.util.HashMap<String, Integer>();
        try {
            Object[] names = (Object[]) XposedHelpers.getStaticObjectField(
                    XposedHelpers.findClass("zz", appLoader), "k");
            for (int i = 0; i < names.length; i++) {
                if (names[i] instanceof String) {
                    table.put((String) names[i], i);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        squareTable = table;
        return table;
    }

    /** Plays the move through the board's own move listener, like a user drag. */
    private static void applyMove(View board, String uci) {
        try {
            int from = engineIndex(uci, 0);
            int to = engineIndex(uci, 2);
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
    private static final int TURN_MINE = 1;
    private static final int TURN_THEIRS = 0;
    private static final int TURN_UNKNOWN = -1;

    private static int turnState(View board) {
        try {
            Object userType = XposedHelpers.getObjectField(board, "h");
            if (userType == null) {
                return TURN_UNKNOWN;
            }
            Class<?> type = userType.getClass();
            Object white = XposedHelpers.getStaticObjectField(type, "a");
            Object black = XposedHelpers.getStaticObjectField(type, "b");
            boolean whiteTurn = Boolean.TRUE.equals(
                    XposedHelpers.callMethod(board, "getWhiteTurn"));
            if (userType == white) {
                playerSide = "putih";
                return whiteTurn ? TURN_MINE : TURN_THEIRS;
            }
            if (userType == black) {
                playerSide = "hitam";
                return whiteTurn ? TURN_THEIRS : TURN_MINE;
            }
            return TURN_UNKNOWN;
        } catch (Throwable ignored) {
            return TURN_UNKNOWN;
        }
    }

    private static boolean isUserTurn(View board) {
        return turnState(board) != TURN_THEIRS;
    }

    /** True for the screens where another person plays the other colour. */
    private static boolean isOnline(Activity activity) {
        String name = activity.getClass().getName();
        return name.endsWith("GameOnlineActivity") || name.endsWith("MainActivity");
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
        positionSetAt = SystemClock.uptimeMillis();
        Debug.log("posisi", key);
        if (!appForeground && Settings.backgroundSound(activity)) {
            playMoveSound(activity);
        }
        scheduledKey = null;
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
                if (!Settings.arrowsEnabled(appContext) && !Settings.autoPlay(appContext)) {
                    continue;
                }
                if (gameFinished()) {
                    log("game over, skip analysis");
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
            int[] map = cellMap;
            int fromIndex;
            int toIndex;
            if (map != null) {
                fromIndex = map[from];
                toIndex = map[to];
            } else {
                boolean flipped = Boolean.TRUE.equals(
                        XposedHelpers.callMethod(board, "getFlip"));
                fromIndex = flipped ? cells.length - 1 - from : from;
                toIndex = flipped ? cells.length - 1 - to : to;
            }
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

    private static String turnInfo() {
        View board = boardRef.get();
        if (board == null) {
            return "-";
        }
        try {
            boolean whiteTurn = Boolean.TRUE.equals(
                    XposedHelpers.callMethod(board, "getWhiteTurn"));
            return (whiteTurn ? "putih" : "hitam")
                    + (isUserTurn(board) ? " (giliran Anda)" : " (bukan giliran Anda)");
        } catch (Throwable t) {
            return "-";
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

    private static final String[] CONTROLLER_FIELDS = {"e0", "c0", "d0", "b0", "f0"};
    private static final java.util.WeakHashMap<Activity, Object> CONTROLLERS =
            new java.util.WeakHashMap<Activity, Object>();

    private static final java.util.WeakHashMap<Activity, Object> GAME_STATES =
            new java.util.WeakHashMap<Activity, Object>();

    static void setGameState(Activity activity, Object state) {
        if (activity == null || state == null) {
            return;
        }
        synchronized (GAME_STATES) {
            GAME_STATES.put(activity, state);
        }
    }

    /** Keeps the game marked as visible after the activity is stopped. */
    static void keepGameVisible(Activity activity) {
        Object state;
        synchronized (GAME_STATES) {
            state = GAME_STATES.get(activity);
        }
        if (state == null) {
            return;
        }
        try {
            XposedHelpers.callMethod(state, "f", true);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    static void setController(Activity activity, Object controller) {
        if (activity == null || controller == null) {
            return;
        }
        synchronized (CONTROLLERS) {
            CONTROLLERS.put(activity, controller);
        }
    }

    /** The game controller (pz1) held by an activity, by known field name. */
    private static Object controllerOf(Activity activity) {
        synchronized (CONTROLLERS) {
            Object known = CONTROLLERS.get(activity);
            if (known != null) {
                return known;
            }
        }
        for (String name : CONTROLLER_FIELDS) {
            try {
                Object value = XposedHelpers.getObjectField(activity, name);
                if (value != null && value.getClass().getName().endsWith("pz1")) {
                    return value;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String currentFenOf(Activity activity) {
        try {
            Object game = engineOf(activity);
            if (game != null) {
                Object fen = call(game, "h");
                if (fen instanceof String) {
                    return (String) fen;
                }
            }
        } catch (Throwable ignored) {
        }
        Object controller = controllerOf(activity);
        if (controller != null) {
            try {
                Object fen = call(controller, "h");
                if (fen instanceof String) {
                    return (String) fen;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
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

    /** Square index with a1 = 0, h8 = 63. */
    private static int squareIndex(String uci, int offset) {
        char file = uci.charAt(offset);
        char rank = uci.charAt(offset + 1);
        if (file < 'a' || file > 'h' || rank < '1' || rank > '8') {
            return -1;
        }
        return (rank - '1') * 8 + (file - 'a');
    }

    /**
     * Works out how board cells relate to squares by comparing the pieces the
     * view holds with the FEN, so the arrow cannot drift from the real board.
     */
    private static void updateCellMap(View board, String fen) {
        if (fen == null) {
            return;
        }
        String key = positionKey(fen);
        if (key.equals(cellMapKey)) {
            return;
        }
        char[] fenBoard = fenBoard(fen);
        if (fenBoard == null) {
            return;
        }
        try {
            Object[] cells = (Object[]) XposedHelpers.getObjectField(board, "o");
            if (cells == null || cells.length < 64) {
                return;
            }
            char[] boardChars = new char[64];
            for (int i = 0; i < 64; i++) {
                Object piece = XposedHelpers.getObjectField(cells[i], "d");
                if (piece == null) {
                    continue;
                }
                Object value = XposedHelpers.callMethod(piece, "getPiece");
                if (value instanceof Character) {
                    boardChars[i] = (Character) value;
                }
            }
            int[][] variants = {{0, 0}, {7, 7}, {0, 7}, {7, 0}};
            String[] names = {"normal", "rot180", "file", "rank"};
            for (int v = 0; v < variants.length; v++) {
                int[] variant = variants[v];
                int[] map = new int[64];
                boolean matches = true;
                for (int rank = 0; rank < 8 && matches; rank++) {
                    for (int file = 0; file < 8 && matches; file++) {
                        int row = variant[0] == 0 ? rank : 7 - rank;
                        int column = variant[1] == 0 ? file : 7 - file;
                        int cell = row * 8 + column;
                        map[rank * 8 + file] = cell;
                        if (fenBoard[rank * 8 + file] != boardChars[cell]) {
                            matches = false;
                        }
                    }
                }
                if (matches) {
                    cellMap = map;
                    cellMapKey = key;
                    cellMapName = names[v];
                    return;
                }
            }
            log("cell map: no match for " + key);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    /** FEN board field as 64 piece chars with a1 = 0. */
    private static char[] fenBoard(String fen) {
        char[] board = new char[64];
        int rank = 7;
        int file = 0;
        for (int i = 0; i < fen.length(); i++) {
            char c = fen.charAt(i);
            if (c == ' ') {
                break;
            }
            if (c == '/') {
                rank--;
                file = 0;
            } else if (c >= '1' && c <= '8') {
                file += c - '0';
            } else {
                if (rank < 0 || file > 7) {
                    return null;
                }
                board[rank * 8 + file] = c;
                file++;
            }
        }
        return board;
    }

    private static void log(String message) {
        if (logCount >= LOG_LIMIT) {
            return;
        }
        logCount++;
        XposedBridge.log("CopyFen: " + message);
    }
}
