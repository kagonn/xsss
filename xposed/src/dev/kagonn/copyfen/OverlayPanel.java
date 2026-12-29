package dev.kagonn.copyfen;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Read-only info panel drawn above other apps: live engine score, best move and
 * the last game result. Values arrive from the host over broadcasts.
 */
final class OverlayPanel {

    interface Host {
        void requestState();

        void openHost();

        void closePanel();
    }

    private final Context context;
    private final Host host;
    private final LinearLayout root;
    private final LinearLayout header;
    private final TextView score;
    private final TextView result;
    private final TextView detail;
    private final TextView stats;
    private final TextView hint;

    OverlayPanel(Context context, Host host) {
        this.context = context;
        this.host = host;

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable panelBackground = new GradientDrawable();
        panelBackground.setColor(0xF21F2124);
        panelBackground.setCornerRadius(dp(12));
        panelBackground.setStroke(dp(1), 0xFF3F8F45);
        root.setBackground(panelBackground);
        int pad = dp(12);
        root.setPadding(pad, dp(6), pad, dp(10));

        header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = new TextView(context);
        title.setText("Copy FEN");
        title.setTextColor(Color.WHITE);
        title.setTextSize(14);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView app = new TextView(context);
        app.setText("Setelan");
        app.setTextColor(0xFF8BC34A);
        app.setTextSize(13);
        app.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                OverlayPanel.this.host.openHost();
            }
        });
        header.addView(app);
        TextView close = new TextView(context);
        close.setText("  \u2715  ");
        close.setTextColor(Color.WHITE);
        close.setTextSize(15);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                OverlayPanel.this.host.closePanel();
            }
        });
        header.addView(close);
        root.addView(header);

        score = new TextView(context);
        score.setText("-");
        score.setTextColor(0xFFBDBDBD);
        score.setTextSize(30);
        score.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(score);

        result = new TextView(context);
        result.setText("Hasil: -");
        result.setTextColor(0xFFE0E0E0);
        result.setTextSize(14);
        result.setPadding(0, dp(2), 0, 0);
        root.addView(result);

        detail = new TextView(context);
        detail.setText("Langkah: -  \u00b7  Giliran: -");
        detail.setTextColor(0xFF9E9E9E);
        detail.setTextSize(11);
        detail.setPadding(0, dp(4), 0, 0);
        root.addView(detail);

        stats = new TextView(context);
        stats.setText("Menang 0  \u00b7  Seri 0  \u00b7  Kalah 0");
        stats.setTextColor(0xFFE0E0E0);
        stats.setTextSize(13);
        stats.setPadding(0, dp(6), 0, 0);
        root.addView(stats);

        hint = new TextView(context);
        hint.setText("Menyambung ke CheckMate...");
        hint.setTextColor(0xFFFFB74D);
        hint.setTextSize(10);
        hint.setPadding(0, dp(4), 0, 0);
        root.addView(hint);
    }

    View view() {
        return root;
    }

    View header() {
        return header;
    }

    void update(Intent state) {
        String value = state.getStringExtra("score");
        if (value == null || value.isEmpty()) {
            value = "-";
        }
        score.setText(value);
        score.setTextColor(scoreColor(value));

        String outcome = state.getStringExtra("result");
        if (outcome == null || outcome.isEmpty()) {
            outcome = "-";
        }
        result.setText("Hasil: " + outcome);
        result.setTextColor(resultColor(outcome));

        String arrow = state.getStringExtra("arrow");
        String turn = state.getStringExtra("turn");
        detail.setText("Langkah: " + (arrow == null ? "-" : arrow)
                + "  \u00b7  Giliran: " + (turn == null ? "-" : turn));

        stats.setText("Menang " + state.getIntExtra("wins", 0)
                + "  \u00b7  Seri " + state.getIntExtra("draws", 0)
                + "  \u00b7  Kalah " + state.getIntExtra("losses", 0));

        hint.setText("Tersambung ke CheckMate");
        hint.setTextColor(0xFF8BC34A);
    }

    void showHint(String text) {
        hint.setText(text);
        hint.setTextColor(0xFFFFB74D);
    }

    private int scoreColor(String value) {
        if (value.startsWith("+")) {
            return 0xFF69F0AE;
        }
        if (value.startsWith("-")) {
            return 0xFFFF5252;
        }
        return 0xFFBDBDBD;
    }

    private int resultColor(String value) {
        String text = value.toLowerCase(java.util.Locale.ROOT);
        if (text.contains("kalah")) {
            return 0xFFFF5252;
        }
        if (text.contains("menang")) {
            return 0xFF69F0AE;
        }
        if (text.contains("seri")) {
            return 0xFFBDBDBD;
        }
        return 0xFFE0E0E0;
    }

    private int dp(int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density);
    }
}
