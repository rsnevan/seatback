package io.github.rsnevan.seatback;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The one screen in the launcher: type the trip, see the legs it found, and a way to switch the green button on. */
public class SetupActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView legsView, serviceView;
    private EditText input;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Trip.load(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(64), dp(40), dp(64), dp(40));
        col.setBackgroundColor(Color.parseColor("#0A101E"));

        col.addView(text("Seatback", 34, Color.parseColor("#F2F4FA"), true));
        col.addView(text("Follow a trip on the TV. Press the green button on the remote, from any app, for the flight card.", 18, Color.parseColor("#9AA3BD"), false));

        input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHint("ET729 21/12/2026, ET823 22/12/2026 to GBE");
        input.setHintTextColor(Color.parseColor("#56607A"));
        input.setText(Trip.text);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setOnEditorActionListener((v, id, ev) -> { save(); return true; });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, -2);
        ilp.topMargin = dp(24);
        col.addView(input, ilp);
        col.addView(text("Flight number and the date it leaves (its own local date). Add \"to\" and an airport code to stop the trip there.", 15, Color.parseColor("#9AA3BD"), false));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.START);
        Button save = new Button(this);
        save.setText("Save trip");
        save.setOnClickListener(v -> save());
        row.addView(save);
        Button acc = new Button(this);
        acc.setText("Accessibility settings");
        acc.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        row.addView(acc);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.topMargin = dp(16);
        col.addView(row, rlp);

        serviceView = text("", 16, Color.parseColor("#FFC94D"), false);
        col.addView(serviceView);
        legsView = text("", 20, Color.parseColor("#F2F4FA"), false);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.topMargin = dp(24);
        col.addView(legsView, llp);
        setContentView(col);
        lookUp();
    }

    @Override
    protected void onResume() {
        super.onResume();
        String on = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean enabled = on != null && on.contains(getPackageName());
        serviceView.setText(enabled ? "" : "The green button is off: switch on Seatback in Accessibility settings.");
    }

    private void save() {
        String why = Trip.set(this, input.getText().toString());
        if (why != null) { legsView.setText(why); return; }
        lookUp();
    }

    private void lookUp() {
        if (!Trip.hasTrip()) { legsView.setText("No trip set."); return; }
        legsView.setText("Looking up " + Trip.text + "…");
        new Thread(() -> {
            Trip.refresh();
            ui.post(this::showLegs);
        }).start();
    }

    private void showLegs() {
        List<Trip.Leg> legs = Trip.legs;
        if (legs.isEmpty()) { legsView.setText(Trip.problem != null ? Trip.problem : "No flights found."); return; }
        SimpleDateFormat f = new SimpleDateFormat("EEE dd/MM HH:mm", Locale.UK);
        StringBuilder s = new StringBuilder();
        for (Trip.Leg l : legs) {
            s.append(l.flight).append("   ").append(l.from.city).append(" → ").append(l.to.city)
             .append("   ").append(f.format(new Date(l.dep() * 1000))).append(" – ").append(f.format(new Date(l.arr() * 1000)))
             .append(l.status.isEmpty() ? "" : "   " + l.status).append('\n');
        }
        s.append(Trip.active() ? "\nGreen button: on" : "\nGreen button: this trip is over");
        legsView.setText(s.toString());
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
