package dev.kagonn.copyfen;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The single control surface of the module, drawn above every app: status, automatic
 * play, engine and log, one tab each. Values arrive from the host over broadcasts and
 * every change goes back the same way, so the host stays the only source of truth.
 */
final class OverlayPanel {

    interface Host {
        void requestState();

        void requestLog();

        void setToggle(String key, boolean value);

        void step(String key, int direction);

        void clearLog();

        void killHost();

        void killSelf();

        void killBoth();

        void openHost();

        void closePanel();
    }

    private static final String[] TABS = {"Status", "Auto", "Engine", "Log", "Sistem"};

    private static final int BG = 0xF21B1D20;
    private static final int BORDER = 0xFF2E3338;
    private static final int ACCENT = 0xFF8BC34A;
    private static final int TEXT = 0xFFE6E6E6;
    private static final int MUTED = 0xFF9AA0A6;
    private static final int DIVIDER = 0x1FFFFFFF;

    private final Context context;
    private final Host host;
    private final LinearLayout root;
    private final LinearLayout header;
    private final LinearLayout tabStrip;
    private final FrameLayout pages;
    private final TextView hint;
    private final List<View> pagesList = new ArrayList<View>();
    private final List<TextView> tabViews = new ArrayList<TextView>();

    private final TextView score;
    private final TextView move;
    private final TextView side;
    private final TextView opponent;
    private View systemPage;
    private final TextView result;
    private final TextView stats;
    private final TextView fen;
    private final TextView log;
    private final ScrollView logScroll;

    private final List<ToggleRow> toggles = new ArrayList<ToggleRow>();
    private final List<NumberRow> numbers = new ArrayList<NumberRow>();

    private final android.os.Handler handler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private int currentTab;
    private long lastLogRequest;

    OverlayPanel(Context context, Host host) {
        this.context = context;
        this.host = host;

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(BG);
        background.setCornerRadius(dp(14));
        background.setStroke(dp(1), BORDER);
        root.setBackground(background);
        root.setPadding(dp(10), dp(6), dp(10), dp(8));

        header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(context);
        title.setText("\u2699  Copy FEN");
        title.setTextColor(Color.WHITE);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView version = new TextView(context);
        version.setText("v" + Settings.VERSION);
        version.setTextColor(MUTED);
        version.setTextSize(10);
        version.setPadding(0, 0, dp(8), 0);
        header.addView(version);

        TextView close = new TextView(context);
        close.setText("\u2715");
        close.setTextColor(MUTED);
        close.setTextSize(15);
        close.setPadding(dp(8), dp(2), dp(2), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                OverlayPanel.this.host.closePanel();
            }
        });
        header.addView(close);
        root.addView(header);

        tabStrip = new LinearLayout(context);
        tabStrip.setOrientation(LinearLayout.HORIZONTAL);
        tabStrip.setPadding(0, dp(4), 0, 0);
        root.addView(tabStrip);

        View line = new View(context);
        line.setBackgroundColor(DIVIDER);
        root.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        pages = new FrameLayout(context);
        root.addView(pages);

        View statusPage = buildStatusPage();
        View autoPage = buildAutoPage();
        View enginePage = buildEnginePage();
        View logPage = buildLogPage();
        systemPage = buildSystemPage();
        addPage(statusPage);
        addPage(autoPage);
        addPage(enginePage);
        addPage(logPage);
        addPage(systemPage);

        hint = new TextView(context);
        hint.setText("Menyambung ke CheckMate...");
        hint.setTextColor(0xFFFFB74D);
        hint.setTextSize(9);
        hint.setPadding(0, dp(4), 0, 0);
        root.addView(hint);

        score = (TextView) statusPage.findViewWithTag("score");
        move = (TextView) statusPage.findViewWithTag("move");
        side = (TextView) statusPage.findViewWithTag("side");
        opponent = (TextView) statusPage.findViewWithTag("opponent");
        result = (TextView) statusPage.findViewWithTag("result");
        stats = (TextView) statusPage.findViewWithTag("stats");
        fen = (TextView) statusPage.findViewWithTag("fen");
        log = (TextView) logPage.findViewWithTag("log");
        logScroll = (ScrollView) logPage.findViewWithTag("logscroll");

        selectTab(0);
    }

    View view() {
        return root;
    }

    View header() {
        return header;
    }

    private void addPage(View page) {
        pages.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pagesList.add(page);
        final int index = pagesList.size() - 1;
        TextView tab = new TextView(context);
        tab.setText(TABS[index]);
        tab.setTextSize(10);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(0, dp(6), 0, dp(6));
        tab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                selectTab(index);
            }
        });
        tabStrip.addView(tab, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabViews.add(tab);
    }

    private void selectTab(int index) {
        currentTab = index;
        for (int i = 0; i < pagesList.size(); i++) {
            boolean active = i == index;
            pagesList.get(i).setVisibility(active ? View.VISIBLE : View.GONE);
            TextView tab = tabViews.get(i);
            tab.setTextColor(active ? Color.WHITE : MUTED);
            tab.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            GradientDrawable highlight = new GradientDrawable();
            highlight.setCornerRadius(dp(7));
            highlight.setColor(active ? 0x338BC34A : 0x00000000);
            tab.setBackground(highlight);
        }
        if (index == 3) {
            host.requestLog();
            lastLogRequest = SystemClock.uptimeMillis();
        }
    }

    private View buildStatusPage() {
        LinearLayout page = page();

        TextView scoreView = new TextView(context);
        scoreView.setTag("score");
        scoreView.setText("-");
        scoreView.setTextColor(TEXT);
        scoreView.setTextSize(26);
        scoreView.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(scoreView);

        page.addView(row("move"));
        page.addView(row("side"));
        page.addView(row("opponent"));
        page.addView(row("result"));
        page.addView(row("stats"));

        TextView fenView = new TextView(context);
        fenView.setTag("fen");
        fenView.setText("-");
        fenView.setTextColor(MUTED);
        fenView.setTextSize(9);
        fenView.setTypeface(Typeface.MONOSPACE);
        fenView.setTextIsSelectable(true);
        GradientDrawable box = new GradientDrawable();
        box.setColor(0x33000000);
        box.setCornerRadius(dp(6));
        box.setStroke(dp(1), DIVIDER);
        fenView.setBackground(box);
        fenView.setPadding(dp(6), dp(4), dp(6), dp(4));
        LinearLayout.LayoutParams fenParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fenParams.topMargin = dp(6);
        page.addView(fenView, fenParams);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);
        actions.addView(button("Salin FEN", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                copyToClipboard("FEN", fen.getText().toString());
            }
        }), weight());
        actions.addView(button("Setelan", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                OverlayPanel.this.host.openHost();
            }
        }), weight());
        page.addView(actions);

        return page;
    }

    private View buildAutoPage() {
        LinearLayout page = page();
        page.addView(toggle("Autoplay", "auto_play"));
        page.addView(toggle("Permainan baru otomatis", "auto_new_game"));
        page.addView(toggle("Puzzle otomatis", "auto_puzzle"));
        page.addView(toggle("Jalan di latar belakang", "background_play"));
        page.addView(toggle("Suara langkah", "background_sound"));
        page.addView(toggle("Panah langkah", "arrows"));
        page.addView(stepper("Jeda langkah", "min_move_ms"));
        page.addView(stepper("Jeda permainan baru", "new_game_delay_ms"));
        return page;
    }

    private View buildEnginePage() {
        LinearLayout page = page();
        page.addView(stepper("Kedalaman", "depth"));
        page.addView(stepper("Thread", "threads"));
        page.addView(stepper("Hash", "hash_mb"));
        page.addView(stepper("Waktu pikir", "think_ms"));
        return page;
    }

    private View buildSystemPage() {
        LinearLayout page = page();

        TextView version = row("version");
        version.setText("Versi " + versionText());
        page.addView(version);

        TextView abi = row("abi");
        abi.setText("Lib APK: " + StockfishEngine.apkAbis(context));
        page.addView(abi);

        TextView players = row("players");
        players.setText("Pemain: -");
        page.addView(players);

        TextView note = row("note");
        note.setText("Tutup paksa menghentikan aplikasi seketika, tanpa menyimpan apa pun.");
        note.setTextSize(9);
        page.addView(note);

        page.addView(killButton("Tutup CheckMate", new Runnable() {
            @Override
            public void run() {
                host.killHost();
            }
        }));
        page.addView(killButton("Tutup Copy FEN", new Runnable() {
            @Override
            public void run() {
                host.killSelf();
            }
        }));
        page.addView(killButton("Tutup keduanya", new Runnable() {
            @Override
            public void run() {
                host.killBoth();
            }
        }));

        return page;
    }

    /** Two taps: the first arms the button for three seconds, the second fires. */
    private View killButton(String label, final Runnable action) {
        final TextView view = button(label, null);
        view.setTextColor(0xFFFF8A80);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        view.setLayoutParams(params);
        view.setOnClickListener(new View.OnClickListener() {
            private long armedAt;
            private final Runnable disarm = new Runnable() {
                @Override
                public void run() {
                    armedAt = 0;
                    view.setText(label);
                }
            };

            @Override
            public void onClick(View clicked) {
                long now = SystemClock.uptimeMillis();
                if (armedAt == 0 || now - armedAt > 3000) {
                    armedAt = now;
                    view.setText("Tekan lagi: " + label);
                    handler.removeCallbacks(disarm);
                    handler.postDelayed(disarm, 3000);
                    return;
                }
                handler.removeCallbacks(disarm);
                armedAt = 0;
                view.setText(label);
                action.run();
            }
        });
        return view;
    }

    private String versionText() {
        String text = Settings.VERSION;
        try {
            text += " (" + context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionCode + ")";
        } catch (Throwable ignored) {
        }
        return text;
    }

    private void updatePlayers(Intent state) {
        TextView view = (TextView) systemPage.findViewWithTag("players");
        if (view != null) {
            view.setText("Pemain: " + value(state, "players", "-"));
        }
    }

    private View buildLogPage() {
        LinearLayout page = page();

        ScrollView scroll = new ScrollView(context);
        scroll.setTag("logscroll");
        TextView logView = new TextView(context);
        logView.setTag("log");
        logView.setText("(belum ada kejadian)");
        logView.setTextColor(MUTED);
        logView.setTextSize(9);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        scroll.addView(logView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);
        actions.addView(button("Salin log", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                copyToClipboard("Log Copy FEN", log.getText().toString());
            }
        }), weight());
        actions.addView(button("Bersihkan", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                OverlayPanel.this.host.clearLog();
            }
        }), weight());
        page.addView(actions);

        return page;
    }

    private LinearLayout page() {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(4), 0, 0);
        return page;
    }

    private TextView row(String tag) {
        TextView view = new TextView(context);
        view.setTag(tag);
        view.setText("-");
        view.setTextColor(MUTED);
        view.setTextSize(11);
        view.setPadding(0, dp(2), 0, 0);
        return view;
    }

    private View toggle(String label, final String key) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        TextView name = new TextView(context);
        name.setText(label);
        name.setTextColor(TEXT);
        name.setTextSize(11);
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView pill = new TextView(context);
        pill.setText("MATI");
        pill.setTextSize(9);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(8), dp(2), dp(8), dp(2));
        row.addView(pill);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                host.setToggle(key, !"AKTIF".contentEquals(pill.getText()));
            }
        });
        toggles.add(new ToggleRow(key, pill));
        return row;
    }

    private View stepper(String label, final String key) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView name = new TextView(context);
        name.setText(label);
        name.setTextColor(TEXT);
        name.setTextSize(11);
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView minus = stepButton("\u2212");
        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                host.step(key, -1);
            }
        });
        row.addView(minus);

        final TextView value = new TextView(context);
        value.setText("-");
        value.setTextColor(TEXT);
        value.setTextSize(10);
        value.setGravity(Gravity.CENTER);
        value.setMinWidth(dp(58));
        row.addView(value);

        TextView plus = stepButton("+");
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                host.step(key, 1);
            }
        });
        row.addView(plus);

        numbers.add(new NumberRow(key, value));
        return row;
    }

    private TextView stepButton(String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(ACCENT);
        view.setTextSize(13);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0x22FFFFFF);
        background.setCornerRadius(dp(6));
        view.setBackground(background);
        view.setPadding(dp(8), 0, dp(8), 0);
        return view;
    }

    private TextView button(String text, View.OnClickListener listener) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(ACCENT);
        view.setTextSize(10);
        view.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0x1AFFFFFF);
        background.setCornerRadius(dp(8));
        background.setStroke(dp(1), 0x33FFFFFF);
        view.setBackground(background);
        view.setPadding(dp(6), dp(6), dp(6), dp(6));
        view.setOnClickListener(listener);
        return view;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.rightMargin = dp(4);
        return params;
    }

    void update(Intent state) {
        String scoreText = value(state, "score", "-");
        score.setText(scoreText);
        score.setTextColor(scoreColor(scoreText));

        String outcome = value(state, "result", "-");
        result.setText("Hasil: " + outcome);
        result.setTextColor(resultColor(outcome));

        move.setText("Langkah: " + value(state, "arrow", "-")
                + "  \u00b7  giliran " + value(state, "turn", "-"));
        side.setText("Sisi: " + value(state, "side", "?"));
        updatePlayers(state);
        opponent.setText("Lawan: " + value(state, "opponent", "-"));
        stats.setText("Menang " + state.getIntExtra("wins", 0)
                + "  \u00b7  Seri " + state.getIntExtra("draws", 0)
                + "  \u00b7  Kalah " + state.getIntExtra("losses", 0));
        fen.setText(value(state, "fen", "-"));

        for (ToggleRow toggle : toggles) {
            toggle.set(state.getBooleanExtra(toggle.key, false));
        }
        for (NumberRow number : numbers) {
            number.set(state.getIntExtra(number.key, 0));
        }

        String text = state.getStringExtra("log");
        if (text != null) {
            log.setText(text);
            logScroll.post(new Runnable() {
                @Override
                public void run() {
                    logScroll.fullScroll(View.FOCUS_DOWN);
                }
            });
        }
        if (currentTab == 3 && SystemClock.uptimeMillis() - lastLogRequest > 1500) {
            host.requestLog();
            lastLogRequest = SystemClock.uptimeMillis();
        }

        hint.setText("Tersambung ke CheckMate");
        hint.setTextColor(ACCENT);
    }

    void showHint(String text) {
        hint.setText(text);
        hint.setTextColor(0xFFFFB74D);
    }

    private void copyToClipboard(String label, String text) {
        try {
            ClipboardManager manager =
                    (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText(label, text));
                Toast.makeText(context, label + " disalin", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String value(Intent state, String key, String fallback) {
        String text = state.getStringExtra(key);
        return TextUtils.isEmpty(text) ? fallback : text;
    }

    private int scoreColor(String value) {
        if (value.startsWith("+")) {
            return 0xFF69F0AE;
        }
        if (value.startsWith("-")) {
            return 0xFFFF5252;
        }
        return TEXT;
    }

    private int resultColor(String value) {
        String text = value.toLowerCase(Locale.ROOT);
        if (text.contains("kalah")) {
            return 0xFFFF5252;
        }
        if (text.contains("menang")) {
            return 0xFF69F0AE;
        }
        if (text.contains("seri")) {
            return MUTED;
        }
        return TEXT;
    }

    private int dp(int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density);
    }

    private final class ToggleRow {
        final String key;
        final TextView pill;

        ToggleRow(String key, TextView pill) {
            this.key = key;
            this.pill = pill;
        }

        void set(boolean on) {
            pill.setText(on ? "AKTIF" : "MATI");
            pill.setTextColor(on ? 0xFF102000 : MUTED);
            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(dp(9));
            background.setColor(on ? ACCENT : 0x22FFFFFF);
            pill.setBackground(background);
        }
    }

    private final class NumberRow {
        final String key;
        final TextView value;

        NumberRow(String key, TextView value) {
            this.key = key;
            this.value = value;
        }

        void set(int number) {
            value.setText(format(key, number));
        }
    }

    private static String format(String key, int number) {
        if ("min_move_ms".equals(key)) {
            return number <= 0 ? "mati" : number + " ms";
        }
        if ("new_game_delay_ms".equals(key) || "think_ms".equals(key)) {
            return number + " ms";
        }
        if ("depth".equals(key)) {
            return number <= 0 ? "waktu" : String.valueOf(number);
        }
        if ("hash_mb".equals(key)) {
            return number + " MB";
        }
        return String.valueOf(number);
    }
}
