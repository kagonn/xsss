package dev.kagonn.copyfen;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;

/**
 * Serves the overlay panel: applies its commands and answers with the current state.
 * The host app owns the settings, so every value the panel shows comes from here.
 */
final class SettingsBridge {

    private static final String ACTION_COMMAND = "dev.kagonn.copyfen.CMD";
    private static final String ACTION_STATE = "dev.kagonn.copyfen.STATE";
    private static final String MODULE_PACKAGE = "dev.kagonn.copyfen";
    private static final String TOKEN = "copyfen-3.14";
    private static final String KEY_LOG_CLEAR = "log_clear";
    private static final String KEY_KILL_HOST = "kill_host";
    private static final int LOG_LINES = 150;

    private static volatile boolean registered;

    private SettingsBridge() {
    }

    static void ensureRegistered(Context context) {
        if (registered) {
            return;
        }
        registered = true;
        try {
            final Context app = context.getApplicationContext();
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ignored, Intent intent) {
                    if (intent == null || !TOKEN.equals(intent.getStringExtra("token"))) {
                        return;
                    }
                    boolean wantLog = intent.getBooleanExtra("want_log", false);
                    String key = intent.getStringExtra("key");
                    if (key != null) {
                        try {
                            if (intent.hasExtra("toggle")) {
                                Settings.setToggle(app, key, intent.getBooleanExtra("toggle", false));
                            } else if (intent.hasExtra("step")) {
                                Settings.stepNumber(app, key, intent.getIntExtra("step", 1));
                            } else if (KEY_KILL_HOST.equals(key)) {
                                new android.os.Handler(android.os.Looper.getMainLooper())
                                        .postDelayed(new Runnable() {
                                            @Override
                                            public void run() {
                                                android.os.Process.killProcess(
                                                        android.os.Process.myPid());
                                            }
                                        }, 250);
                                return;
                            } else if (KEY_LOG_CLEAR.equals(key)) {
                                Debug.clear();
                                wantLog = true;
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(t);
                        }
                    }
                    reply(app, wantLog);
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_COMMAND);
            if (Build.VERSION.SDK_INT >= 33) {
                Method method = Context.class.getMethod("registerReceiver",
                        BroadcastReceiver.class, IntentFilter.class, int.class);
                method.invoke(app, receiver, filter, 2);
            } else {
                app.registerReceiver(receiver, filter);
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static void reply(Context context, boolean wantLog) {
        Intent state = new Intent(ACTION_STATE);
        state.setPackage(MODULE_PACKAGE);
        state.putExtra("token", TOKEN);
        state.putExtra("version", Settings.VERSION);
        state.putExtra("arrows", Settings.arrowsEnabled(context));
        state.putExtra("auto_play", Settings.autoPlay(context));
        state.putExtra("min_move_ms", Settings.minMoveMs(context));
        state.putExtra("auto_new_game", Settings.autoNewGame(context));
        state.putExtra("new_game_delay_ms", Settings.newGameDelayMs(context));
        state.putExtra("auto_puzzle", Settings.autoPuzzle(context));
        state.putExtra("background_play", Settings.backgroundPlay(context));
        state.putExtra("background_sound", Settings.backgroundSound(context));
        state.putExtra("think_ms", Settings.thinkMs(context));
        state.putExtra("depth", Settings.depth(context));
        state.putExtra("threads", Settings.threads(context));
        state.putExtra("hash_mb", Settings.hashMb(context));
        state.putExtra("score", StockfishEngine.get(context).score());
        state.putExtra("result", BestMoveArrows.lastResultText());
        state.putExtra("arrow", BestMoveArrows.arrowText());
        state.putExtra("turn", BestMoveArrows.turnText());
        state.putExtra("side", BestMoveArrows.sideText());
        state.putExtra("fen", BestMoveArrows.fenText());
        state.putExtra("opponent", BestMoveArrows.opponentText());
        state.putExtra("players", BestMoveArrows.playerCountText());
        state.putExtra("wins", Settings.wins(context));
        state.putExtra("draws", Settings.draws(context));
        state.putExtra("losses", Settings.losses(context));
        if (wantLog) {
            state.putExtra("log", Debug.dump(LOG_LINES));
        }
        context.sendBroadcast(state);
    }
}
