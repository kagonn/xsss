package dev.kagonn.copyfen;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Field;
import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Adds a "FEN" chip to every move row of the CheckMate move history (tap to
 * copy the position FEN, long press for settings) and draws the best move of
 * the current position as an arrow, computed by the bundled Stockfish 11.
 */
public final class CopyFenModule implements IXposedHookLoadPackage {

    private static final String PKG = "com.splendapps.checkmate";
    private static final int CHIP_ID = 0x00F3F3F3;
    private static final int AUTO_ID = 0x00F3F3F4;
    private static final int STR_COPIED = 0x7f130146;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (lp == null || !PKG.equals(lp.packageName)) {
            return;
        }
        try {
            // o02 is the move list adapter, e(o94 holder, int position) binds a row.
            XposedHelpers.findAndHookMethod("o02", lp.classLoader, "e", "o94", int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getThrowable() != null) {
                                return;
                            }
                            try {
                                bindChip(param.thisObject, param.args[0], (Integer) param.args[1]);
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
            XposedBridge.log("CopyFen: move list hook installed");
        } catch (Throwable t) {
            XposedBridge.log("CopyFen: move list hook not installed: " + t);
        }
        try {
            BestMoveArrows.installPlayerHooks(lp.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }

        boolean boardHook = false;
        try {
            XposedHelpers.findAndHookMethod(
                    "com.splendapps.checkmate.widget.chessboard.ChessBoardView",
                    lp.classLoader, "dispatchDraw", Canvas.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                BestMoveArrows.onBoardDrawn((View) param.thisObject,
                                        (Canvas) param.args[0]);
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
            boardHook = true;
            XposedBridge.log("CopyFen: board hook installed");
        } catch (Throwable t) {
            XposedBridge.log("CopyFen: board hook not installed: " + t);
        }

        boolean fenHook = false;
        try {
            XposedHelpers.findAndHookMethod(
                    "com.splendapps.checkmate.widget.chessboard.ChessBoardView",
                    lp.classLoader, "setFen", String.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                BestMoveArrows.onBoardFenChanged((View) param.thisObject,
                                        (String) param.args[0]);
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
            fenHook = true;
            XposedBridge.log("CopyFen: setFen hook installed");
        } catch (Throwable t) {
            XposedBridge.log("CopyFen: setFen hook not installed: " + t);
        }

        installGameOverHooks(lp.classLoader);
        installControllerHook(lp.classLoader);
        installResumeHook(lp.classLoader);
        installWindowHooks();
        installBackgroundHooks(lp.classLoader);

        BestMoveArrows.setHookStatus(boardHook, fenHook);
        Debug.log("init", "hook papan=" + boardHook + " setFen=" + fenHook);
    }

    /**
     * Going to the background makes the app mark the game as not visible. The
     * game state is captured from R0() and the flag is set back afterwards, so
     * the match keeps running without touching the activity lifecycle itself.
     */
    private static void installBackgroundHooks(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.splendapps.checkmate.activity.GameOnlineActivity", classLoader, "R0",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                BestMoveArrows.setGameState((Activity) param.thisObject,
                                        param.getResult());
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log("CopyFen: R0 hook: " + t);
        }

        String[] activities = {
                "com.splendapps.checkmate.activity.GameOnlineActivity",
                "com.splendapps.checkmate.activity.GameComputerActivity",
                "com.splendapps.checkmate.activity.GameGuestActivity"};
        int installed = 0;
        for (String name : activities) {
            try {
                XposedHelpers.findAndHookMethod(name, classLoader, "onStop", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Activity activity = (Activity) param.thisObject;
                        try {
                            if (Settings.backgroundPlay(activity)) {
                                BestMoveArrows.keepGameVisible(activity);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(t);
                        }
                    }
                });
                installed++;
            } catch (Throwable t) {
                XposedBridge.log("CopyFen: onStop hook " + name + ": " + t);
            }
        }
        XposedBridge.log("CopyFen: background hooks " + installed);
    }

    /** Records dialog and popup windows, because the system window list is often closed to us. */
    private static void installWindowHooks() {
        try {
            XposedHelpers.findAndHookMethod("android.app.Dialog", null, "show",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                android.app.Dialog dialog = (android.app.Dialog) param.thisObject;
                                android.view.Window window = dialog.getWindow();
                                if (window != null) {
                                    BestMoveArrows.onWindowShown(window.getDecorView());
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod("android.widget.PopupWindow", null,
                    "showAtLocation", View.class, int.class, int.class, int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            recordPopup(param.thisObject);
                        }
                    });
            XposedHelpers.findAndHookMethod("android.widget.PopupWindow", null,
                    "showAsDropDown", View.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            recordPopup(param.thisObject);
                        }
                    });
            XposedBridge.log("CopyFen: window hooks installed");
        } catch (Throwable t) {
            XposedBridge.log("CopyFen: window hooks not installed: " + t);
        }
    }

    private static void recordPopup(Object popup) {
        try {
            View content = (View) XposedHelpers.callMethod(popup, "getContentView");
            if (content != null) {
                Debug.log("jendela", "popup " + content.getClass().getSimpleName());
                BestMoveArrows.onWindowShown(content.getRootView());
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static void installResumeHook(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod("android.app.Activity", classLoader, "onResume",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                BestMoveArrows.setCurrentActivity((Activity) param.thisObject);
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod("android.app.Activity", classLoader, "onPause",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                BestMoveArrows.setAppPaused((Activity) param.thisObject);
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
            XposedBridge.log("CopyFen: resume hook installed");
        } catch (Throwable t) {
            XposedBridge.log("CopyFen: resume hook not installed: " + t);
        }
    }

    private static void installControllerHook(ClassLoader classLoader) {
        try {
            Class<?> controller = XposedHelpers.findClass("pz1", classLoader);
            XposedBridge.hookAllConstructors(controller, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        for (Object arg : param.args) {
                            if (arg instanceof Activity) {
                                BestMoveArrows.setController((Activity) arg, param.thisObject);
                                break;
                            }
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(t);
                    }
                }
            });
            XposedBridge.log("CopyFen: controller hook installed");
        } catch (Throwable t) {
            XposedBridge.log("CopyFen: controller hook not installed: " + t);
        }
    }

    private static void installGameOverHooks(ClassLoader classLoader) {
        String[] targets = {"e52", "fm1", "li0", "qf4", "yn"};
        int installed = 0;
        for (String target : targets) {
            try {
                Class<?> clazz = XposedHelpers.findClass(target, classLoader);
                Class<?> state = XposedHelpers.findClass("lz1", classLoader);
                XposedHelpers.findAndHookMethod(clazz, "x", state, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Activity activity = activityOf(param.thisObject);
                            if (activity != null) {
                                BestMoveArrows.onGameOver(activity);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(t);
                        }
                    }
                });
                installed++;
            } catch (Throwable t) {
                XposedBridge.log("CopyFen: game over hook " + target + " skipped");
            }
        }
        XposedBridge.log("CopyFen: game over hooks " + installed);
        BestMoveArrows.setGameOverHooks(installed);
        BestMoveArrows.startDialogWatch();
    }

    private static Activity activityOf(Object target) {
        if (target instanceof Activity) {
            return (Activity) target;
        }
        if (target == null) {
            return null;
        }
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType().isPrimitive()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(target);
                    if (value instanceof Activity) {
                        return (Activity) value;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static void bindChip(Object adapter, Object holder, int position) {
        Object binding = XposedHelpers.getObjectField(holder, "u");
        if (binding == null) {
            return;
        }
        Object rowObject = XposedHelpers.getObjectField(binding, "n");
        if (!(rowObject instanceof LinearLayout)) {
            return;
        }
        LinearLayout row = (LinearLayout) rowObject;

        TextView chip = row.findViewById(CHIP_ID);
        if (chip == null) {
            chip = createChip(row.getContext());
            chip.setId(CHIP_ID);
            row.addView(chip, chip.getLayoutParams());
        }

        TextView autoChip = row.findViewById(AUTO_ID);
        if (autoChip == null) {
            autoChip = createChip(row.getContext());
            autoChip.setId(AUTO_ID);
            autoChip.setContentDescription("Toggle auto play best move");
            row.addView(autoChip, autoChip.getLayoutParams());
        }

        int viewType;
        try {
            viewType = (Integer) XposedHelpers.callMethod(adapter, "c", position);
        } catch (Throwable t) {
            viewType = -1;
        }

        if (viewType == 0) {
            final int adapterPosition = position;
            final Object source = adapter;
            chip.setVisibility(View.VISIBLE);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copyFen(source, adapterPosition, v);
                }
            });
            chip.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    Settings.showDialog(v.getContext());
                    return true;
                }
            });

            autoChip.setVisibility(View.VISIBLE);
            updateAutoChip(autoChip);
            autoChip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Context context = v.getContext();
                    Settings.setAutoPlay(context, !Settings.autoPlay(context));
                    BestMoveArrows.onSettingsChanged(context);
                    updateAutoChip((TextView) v);
                }
            });
        } else {
            chip.setVisibility(View.GONE);
            chip.setOnClickListener(null);
            chip.setOnLongClickListener(null);
            autoChip.setVisibility(View.GONE);
            autoChip.setOnClickListener(null);
        }
    }

    private static void updateAutoChip(TextView chip) {
        boolean on = Settings.autoPlay(chip.getContext());
        chip.setText(on ? "AUTO ON" : "AUTO");
        chip.setTextColor(on ? 0xFF00C853 : 0xFF9E9E9E);
        float density = chip.getContext().getResources().getDisplayMetrics().density;
        GradientDrawable background = new GradientDrawable();
        background.setColor(on ? 0x3300C853 : 0x33808080);
        background.setCornerRadius(4f * density);
        chip.setBackground(background);
    }

    private static TextView createChip(Context context) {
        TextView chip = new TextView(context);
        chip.setText("FEN");
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        chip.setGravity(Gravity.CENTER);
        chip.setIncludeFontPadding(false);
        chip.setTextColor(0xFF9E9E9E);
        chip.setContentDescription("Copy FEN");
        chip.setClickable(true);
        chip.setFocusable(false);

        float density = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(6f * density);
        chip.setPadding(pad, pad / 2, pad, pad / 2);

        GradientDrawable background = new GradientDrawable();
        background.setColor(0x33808080);
        background.setCornerRadius(4f * density);
        chip.setBackground(background);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.setMarginStart(pad / 2);
        chip.setLayoutParams(lp);
        return chip;
    }

    private static void copyFen(Object adapter, int position, View anchor) {
        Activity activity = null;
        try {
            Object fragment = XposedHelpers.getObjectField(adapter, "g");
            if (fragment != null) {
                activity = (Activity) XposedHelpers.callMethod(fragment, "getActivity");
            }
        } catch (Throwable ignored) {
        }

        int moveIndex = moveIndexOf(adapter, position);
        String fen = null;

        Object engine = null;
        if (activity != null) {
            engine = findEngine(activity);
        }
        if (engine == null) {
            engine = engineForMove(adapter, position);
        }
        if (engine != null) {
            try {
                fen = (String) XposedHelpers.callMethod(engine, "j", moveIndex);
            } catch (Throwable ignored) {
            }
        }
        if ((fen == null || fen.isEmpty()) && activity != null) {
            try {
                Object liveEngine = XposedHelpers.callMethod(activity, "o0");
                if (liveEngine != null) {
                    fen = (String) XposedHelpers.callMethod(liveEngine, "h");
                }
            } catch (Throwable ignored) {
            }
        }
        if (fen == null || fen.isEmpty()) {
            toast(anchor, "FEN not available");
            return;
        }

        Context context = anchor.getContext();
        try {
            ClipboardManager clipboard =
                    (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("FEN", fen));
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }

        String copied = "Copied";
        try {
            copied = context.getString(STR_COPIED);
        } catch (Throwable ignored) {
        }
        toast(anchor, copied);
    }

    /** Maps an adapter position to the move index used by the engine FEN history. */
    private static int moveIndexOf(Object adapter, int position) {
        try {
            Object id = XposedHelpers.callMethod(adapter, "b", position);
            if (id instanceof Long) {
                return (int) ((Long) id).longValue();
            }
        } catch (Throwable ignored) {
        }
        return position;
    }

    /** Engine wrapper stored on the move item itself (nz1.b), if available. */
    private static Object engineForMove(Object adapter, int position) {
        try {
            List<?> items = (List<?>) XposedHelpers.getObjectField(adapter, "f");
            Object item = items.get(position);
            Object move = XposedHelpers.getObjectField(item, "a");
            Object engine = XposedHelpers.getObjectField(move, "b");
            if (engine != null && engine.getClass().getName().equals("pz1")) {
                return engine;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Finds the per-game engine wrapper (obfuscated type pz1) holding the FEN history. */
    private static Object findEngine(Activity activity) {
        for (Class<?> type = activity.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!field.getType().getName().equals("pz1")) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(activity);
                    if (value != null) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static void toast(View anchor, String message) {
        try {
            Toast.makeText(anchor.getContext(), message, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
