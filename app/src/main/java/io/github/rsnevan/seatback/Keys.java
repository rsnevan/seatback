package io.github.rsnevan.seatback;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * The remote's green button, from anywhere on the TV, shows the flight card over whatever is on, and hides it.
 * An accessibility service is the only way an app may hear a key while another app is in front. It hears only
 * green, and only while a trip is set and not long over; every other key, and green the rest of the time, goes
 * to the TV as usual.
 *
 * Switch it on in Settings, Accessibility, or over ADB (keeping any other services in the list):
 *   settings put secure enabled_accessibility_services io.github.rsnevan.seatback/.Keys
 *   settings put secure accessibility_enabled 1
 *
 * From a computer over ADB (keys sent over ADB don't pass through accessibility services):
 *   am broadcast -a io.github.rsnevan.seatback.CARD                       show or hide the card
 *   am broadcast -a io.github.rsnevan.seatback.CARD --ez snap true        save a picture of it in the app's files
 *   am broadcast -a io.github.rsnevan.seatback.CARD --es trip "ET729 21/12/2026, ET823 22/12/2026 to GBE"
 * Only the shell (and the system) holds the DUMP permission these need, so other apps on the TV can't send them.
 */
public class Keys extends AccessibilityService {
    private Card card;
    private BroadcastReceiver receiver;

    @Override
    protected void onServiceConnected() {
        Trip.load(this);
        card = new Card(this);
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                String trip = i.getStringExtra("trip");
                if (trip != null) { Log.i("Seatback", "trip: " + Trip.set(c, trip)); card.hide(); return; }
                if (i.getBooleanExtra("snap", false)) { card.snap(); return; }
                toggle();
            }
        };
        IntentFilter f = new IntentFilter("io.github.rsnevan.seatback.CARD");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, "android.permission.DUMP", null, Context.RECEIVER_EXPORTED);
        else registerReceiver(receiver, f, "android.permission.DUMP", null);
    }

    private void toggle() {
        if (card.showing()) card.hide(); else if (Trip.active()) card.show();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_PROG_GREEN || !Trip.active()) return false;
        if (e.getAction() == KeyEvent.ACTION_UP && e.getRepeatCount() == 0) {
            Log.i("Seatback", "green: card " + (card.showing() ? "off" : "on"));
            toggle();
        }
        return true;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        if (card != null) card.hide();
        if (receiver != null) unregisterReceiver(receiver);
        super.onDestroy();
    }
}
