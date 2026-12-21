package io.github.rsnevan.seatback;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.io.DataInputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The flight card: top right over whatever is on, like a seat-back map. The leg's route, the path flown so far,
 * the plane where it is now, and height, speed, distance and time to go, in the TV's own time zone. Between
 * position reports the plane is moved on from its last report at its last speed and heading, so it doesn't
 * jump; with no report for over two minutes (no receivers over deserts and oceans) it is moved along the route
 * at its last speed, and the card says it's an estimate. Owned by Keys; it takes no keys itself.
 */
final class Card {
    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private MapView view;
    private boolean polling;

    Card(Context accessibilityService) { ctx = accessibilityService; }

    boolean showing() { return view != null; }

    void show() {
        if (view != null) return;
        wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        view = new MapView(ctx);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            px(760), px(750),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = px(36);
        lp.y = px(36);
        wm.addView(view, lp);
        poll();
        tick();
    }

    /** The card as a PNG in the app's files, for checking it from a computer (live TV can't be screenshotted). */
    void snap() {
        if (view == null) return;
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(view.getWidth(), view.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(b));
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(ctx.getExternalFilesDir(null), "flight.png"))) {
            b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o);
        } catch (Exception ignored) { }
    }

    void hide() {
        if (view != null) { wm.removeView(view); view = null; }
    }

    /** Fresh data every 15 s while the card is up and the plane is in the air, every minute otherwise. */
    private void poll() {
        if (view == null || polling) return;
        polling = true;
        new Thread(() -> {
            Trip.refresh();
            ui.post(() -> {
                polling = false;
                if (view == null) return;
                view.invalidate();
                Trip.Leg l = Trip.current();
                ui.postDelayed(this::poll, l != null && l.live ? 15000 : 60000);
            });
        }).start();
    }

    /** Redraw every second so the plane glides and the clocks count down. */
    private void tick() {
        if (view == null) return;
        if (!Trip.active()) { hide(); return; }
        view.invalidate();
        ui.postDelayed(this::tick, 1000);
    }

    private int px(float at1080) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return Math.round(at1080 * Math.min(dm.heightPixels, dm.widthPixels) / 1080f);
    }

    // ---------------------------------------------------------------------------------------------------------

    private static final int INK = Color.parseColor("#F2F4FA"), DIM = Color.parseColor("#9AA3BD"),
        AMBER = Color.parseColor("#FFC94D"), GREEN = Color.parseColor("#5BD69A"), RED = Color.parseColor("#FF6B6B"), SEA = Color.parseColor("#0E2440"),
        LAND = Color.parseColor("#2A3B52"), BORDER = Color.parseColor("#3E526D"), CARD = Color.argb(240, 10, 16, 30);

    /** Cities drawn small, as on a seat-back map: Natural Earth's populated places, biggest first. */
    private static final class Place { final String name; final float lat, lon; final int rank; Place(String n, float la, float lo, int r) { name = n; lat = la; lon = lo; rank = r; } }
    private static List<Place> places;

    private static synchronized List<Place> places(Context ctx) {
        if (places != null) return places;
        List<Place> out = new ArrayList<>();
        try (InputStream in = ctx.getAssets().open("places.bin"); DataInputStream d = new DataInputStream(new java.io.BufferedInputStream(in))) {
            int n = d.readInt();
            for (int i = 0; i < n; i++) {
                int rank = d.readUnsignedByte();
                float la = d.readShort() / 100f, lo = d.readShort() / 100f;
                byte[] b = new byte[d.readUnsignedByte()];
                d.readFully(b);
                out.add(new Place(new String(b, "UTF-8"), la, lo, rank));
            }
        } catch (Exception ignored) { }
        places = out;
        return out;
    }

    private static List<float[]> land;
    private static final List<float[]> boxes = new ArrayList<>();

    private static synchronized List<float[]> land(Context ctx) {
        if (land != null) return land;
        List<float[]> rings = new ArrayList<>();
        try (InputStream in = ctx.getAssets().open("countries.bin"); DataInputStream d = new DataInputStream(new java.io.BufferedInputStream(in))) {
            int n = d.readInt();
            for (int i = 0; i < n; i++) {
                int m = d.readInt();
                float[] r = new float[m * 2];
                for (int k = 0; k < m; k++) { r[k * 2] = d.readShort() / 100f; r[k * 2 + 1] = d.readShort() / 100f; }
                rings.add(r);
                float x0 = 999, x1 = -999, y0 = 999, y1 = -999;
                for (int k = 0; k < m; k++) { x0 = Math.min(x0, r[k * 2]); x1 = Math.max(x1, r[k * 2]); y0 = Math.min(y0, r[k * 2 + 1]); y1 = Math.max(y1, r[k * 2 + 1]); }
                boxes.add(new float[]{x0, y0, x1, y1});
            }
        } catch (Exception ignored) { }
        land = rings;
        return rings;
    }

    private final class MapView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF r = new RectF();
        private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        // the map's window onto the world, worked out each frame
        private double cLat, cLon, kx, ky, ox, oy;

        MapView(Context c) { super(c); }

        private float s(float v) { return px(v); }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            long now = System.currentTimeMillis() / 1000;
            Trip.Leg leg = Trip.current();
            boolean done = Trip.allLanded();
            List<Trip.Leg> legs = Trip.legs;

            p.setStyle(Paint.Style.FILL);
            p.setColor(CARD);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, s(18), s(18), p);

            float pad = s(24);
            if (leg == null) {
                text(c, "Seatback", pad, s(50), 31, INK, true, Paint.Align.LEFT);
                text(c, Trip.problem != null ? Trip.problem : "Getting " + Trip.text + "\u2026", pad, s(88), 24, Trip.problem != null ? AMBER : DIM, false, Paint.Align.LEFT);
                return;
            }
            Trip.Leg first = legs.get(0), last = legs.get(legs.size() - 1);
            // --- header ---
            text(c, leg.flight + "   " + leg.from.city + "  →  " + leg.to.city, pad, s(50), 31, INK, true, Paint.Align.LEFT);
            String status; int stColor = DIM;
            double[] pos = position(leg, now);
            boolean estimated = pos != null && pos[6] > 0;
            if (done) { status = "Landed in " + last.to.city + " " + clock(last.arr(), now); stColor = GREEN; }
            else if (leg.departed()) { status = "In the air · lands " + clock(leg.arr(), now); stColor = AMBER; }
            else {
                Trip.Leg prev = prevLeg(leg);
                String where = prev == null ? "Boarding soon in " + leg.from.city : "Stop in " + leg.from.city;
                status = where + " · leaves " + clock(leg.dep(), now);
                if (prev == null && now < leg.dep() - 3 * 3600) status = "Leaves " + leg.from.city + " " + clock(leg.dep(), now);
            }
            text(c, status, pad, s(88), 24, stColor, false, Paint.Align.LEFT);
            // delay tag, top right: departure delay before take-off, arrival delay after
            {
                Trip.Leg tl = done ? last : leg;
                String st = tl.status.toLowerCase(Locale.US);
                long late = tl.departed() || done ? tl.arr() - tl.schedArr : tl.dep() - tl.schedDep;
                String tag; int tagColor;
                if (st.contains("cancel")) { tag = "Cancelled"; tagColor = RED; }
                else if (st.contains("divert")) { tag = "Diverted"; tagColor = RED; }
                else if (late >= 15 * 60) { tag = dur(late) + " late"; tagColor = late >= 45 * 60 ? RED : AMBER; }
                else if (late >= 5 * 60) { tag = dur(late) + " late"; tagColor = AMBER; }
                else if (late <= -5 * 60) { tag = dur(-late) + " early"; tagColor = GREEN; }
                else { tag = "On time"; tagColor = GREEN; }
                float tw = textWidth(tag, 22);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(60, Color.red(tagColor), Color.green(tagColor), Color.blue(tagColor)));
                r.set(w - pad - tw - s(28), s(20), w - pad, s(60));
                c.drawRoundRect(r, s(20), s(20), p);
                text(c, tag, w - pad - s(14), s(48), 22, tagColor, true, Paint.Align.RIGHT);
            }
            text(c, zoneName() + " time", w - pad, s(88), 18, DIM, false, Paint.Align.RIGHT);

            // --- map ---
            float mx = pad, my = s(108), mw = w - 2 * pad, mh = s(380);
            frame(leg, pos, mw, mh);
            c.save();
            r.set(mx, my, mx + mw, my + mh);
            path.reset();
            path.addRoundRect(r, s(12), s(12), Path.Direction.CW);
            c.clipPath(path);
            c.translate(mx, my);
            p.setColor(SEA);
            c.drawRect(0, 0, mw, mh, p);
            List<float[]> rings = land(ctx);
            double vw = mw / kx / 2 + 1, vh = mh / ky / 2 + 1;
            for (int ri = 0; ri < rings.size(); ri++) {
                float[] ring = rings.get(ri), bb = boxes.get(ri);
                if (bb[2] < cLon - vw || bb[0] > cLon + vw || bb[3] < cLat - vh || bb[1] > cLat + vh) continue;
                path.reset();
                for (int k = 0; k < ring.length; k += 2) {
                    float x = X(ring[k], ring[k + 1]), y = Y(ring[k + 1]);
                    if (k == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                p.setStyle(Paint.Style.FILL); p.setColor(LAND); c.drawPath(path, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(s(1.2f)); p.setColor(BORDER); c.drawPath(path, p);
            }
            // cities, biggest first, skipping any that would crowd one already drawn or an airport
            List<RectF> taken = new ArrayList<>();
            for (Trip.Airport a : new Trip.Airport[]{leg.from, leg.to}) {
                float ax = X(a.lon, a.lat), ay = Y(a.lat);
                taken.add(new RectF(ax - s(20), ay - s(40), ax + s(20) + textWidth(a.city, 23) + s(30), ay + s(20)));
                taken.add(new RectF(ax - s(30) - textWidth(a.city, 23), ay - s(40), ax + s(20), ay + s(20)));
            }
            int drawn = 0;
            for (Place pl : places(ctx)) {
                if (drawn >= 14) break;
                float x = X(pl.lon, pl.lat), y = Y(pl.lat);
                if (x < s(10) || x > mw - s(110) || y < s(24) || y > mh - s(10)) continue;
                RectF box = new RectF(x - s(6), y - s(18), x + s(10) + textWidth(pl.name, 17), y + s(8));
                boolean clash = false;
                for (RectF o : taken) if (RectF.intersects(o, box)) { clash = true; break; }
                if (clash) continue;
                taken.add(box);
                drawn++;
                p.setStyle(Paint.Style.FILL); p.setColor(DIM); c.drawCircle(x, y, s(3), p);
                text(c, pl.name, x + s(7), y + s(6), 17, DIM, false, Paint.Align.LEFT);
            }
            // whole trip faint, this leg dashed
            for (Trip.Leg l : legs) route(c, l.from, l.to, l == leg ? Color.argb(200, 242, 244, 250) : Color.argb(80, 242, 244, 250), l == leg);
            // flown
            List<double[]> trail = leg.trail;
            if (!trail.isEmpty() && leg.departed()) {
                path.reset();
                path.moveTo(X(leg.from.lon, leg.from.lat), Y(leg.from.lat));
                for (double[] t : trail) path.lineTo(X(t[1], t[0]), Y(t[0]));
                if (pos != null) path.lineTo(X(pos[1], pos[0]), Y(pos[0]));
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(s(4)); p.setColor(AMBER); p.setPathEffect(null);
                p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
                c.drawPath(path, p);
            }
            airport(c, leg.from, mw, mh, !leg.departed() || pos == null && !done ? s(30) : s(14));
            airport(c, leg.to, mw, mh, done ? s(30) : s(14));
            if (pos != null) plane(c, pos);
            else if (done) plane(c, new double[]{last.to.lat, last.to.lon, 0, 0, bearing(last.from, last.to), now, 0});
            else if (!leg.departed()) plane(c, new double[]{leg.from.lat, leg.from.lon, 0, 0, bearing(leg.from, leg.to), now, 0});
            // freshness
            String fresh = null;
            if (pos != null) {
                long age = now - (long) pos[5];
                fresh = estimated ? "Estimated · no live signal for " + dur(age) : age < 60 ? "Live" : "Live · " + dur(age) + " ago";
            }
            if (fresh != null) {
                p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(190, 0, 0, 0));
                float tw = textWidth(fresh, 18);
                r.set(mw - tw - s(28), mh - s(40), mw - s(8), mh - s(8));
                c.drawRoundRect(r, s(8), s(8), p);
                text(c, fresh, mw - s(18), mh - s(17), 18, estimated ? AMBER : GREEN, false, Paint.Align.RIGHT);
            }
            c.restore();

            // --- numbers ---
            float gy = my + mh + s(30), colW = (w - 2 * pad) / 3f;
            String[][] cells = new String[6][];
            if (pos != null && leg.departed() && !done) {
                double togo = km(pos[0], pos[1], leg.to.lat, leg.to.lon);
                long left = Math.max(0, leg.arr() - now);
                cells[0] = new String[]{"Height", pos[2] > 0 ? String.format(Locale.US, "%,d ft", Math.round(pos[2] / 100) * 100) : "On the ground"};
                cells[1] = new String[]{"Speed", pos[3] > 0 ? String.format(Locale.US, "%,d km/h", Math.round(pos[3] * 1.852)) : "–"};
                cells[2] = new String[]{"To " + leg.to.city, String.format(Locale.US, "%,d km", Math.round(togo))};
                cells[3] = new String[]{"Time left", dur(left)};
                cells[4] = new String[]{changed(leg.arr(), leg.schedArr) ? "Lands (was " + clock(leg.schedArr, now) + ")" : "Lands", clock(leg.arr(), now)};
                cells[5] = new String[]{"In " + last.to.city, clock(last.arr(), now)};
            } else {
                Trip.Leg prev = prevLeg(leg);
                cells[0] = new String[]{done ? "Landed" : changed(leg.dep(), leg.schedDep) ? "Leaves (was " + clock(leg.schedDep, now) + ")" : "Leaves", done ? clock(last.arr(), now) : clock(leg.dep(), now)};
                cells[1] = new String[]{"Flight time", dur(leg.schedArr - leg.schedDep)};
                cells[2] = new String[]{"Distance", String.format(Locale.US, "%,d km", Math.round(km(leg.from.lat, leg.from.lon, leg.to.lat, leg.to.lon)))};
                cells[3] = new String[]{done ? "From " + first.from.city : prev == null ? "Starts in" : "On the ground", done ? dur(last.arr() - first.dep()) : dur(Math.max(0, leg.dep() - now))};
                cells[4] = new String[]{"Lands", clock(leg.arr(), now)};
                cells[5] = new String[]{"In " + last.to.city, clock(last.arr(), now)};
            }
            for (int i = 0; i < 6; i++) {
                float x = pad + (i % 3) * colW, y = gy + (i / 3) * s(78);
                text(c, cells[i][0], x, y, 18, DIM, false, Paint.Align.LEFT);
                text(c, cells[i][1], x, y + s(36), 29, INK, true, Paint.Align.LEFT);
            }

            // --- trip strip ---
            float sy = h - s(30), sx0 = pad + s(10), sx1 = w - pad - s(10);
            int n = legs.size();
            float seg = (sx1 - sx0) / n;
            for (int i = 0; i < n; i++) {
                Trip.Leg l = legs.get(i);
                double f = l.landed() ? 1 : !l.departed() ? 0 : pos != null && l == leg
                    ? Math.max(0, Math.min(1, 1 - km(pos[0], pos[1], l.to.lat, l.to.lon) / km(l.from.lat, l.from.lon, l.to.lat, l.to.lon))) : 0;
                float a = sx0 + i * seg, b = a + seg;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(s(5)); p.setStrokeCap(Paint.Cap.ROUND); p.setPathEffect(null);
                p.setColor(Color.argb(70, 242, 244, 250)); c.drawLine(a, sy, b, sy, p);
                if (f > 0) { p.setColor(AMBER); c.drawLine(a, sy, (float) (a + seg * f), sy, p); }
            }
            for (int i = 0; i <= n; i++) {
                float x = sx0 + i * seg;
                boolean reached = i == 0 ? first.departed() : legs.get(i - 1).landed();
                Trip.Airport stop = i == 0 ? first.from : legs.get(i - 1).to;
                p.setStyle(Paint.Style.FILL); p.setColor(reached ? AMBER : Color.parseColor("#56607A"));
                c.drawCircle(x, sy, s(8), p);
                text(c, stop.code, x, sy - s(16), 18, reached ? INK : DIM, true, Paint.Align.CENTER);
            }
        }

        // --- map geometry: equirectangular around the middle, scaled to fit leg + plane with a margin ---
        private void frame(Trip.Leg leg, double[] pos, float mw, float mh) {
            double la0 = Math.min(leg.from.lat, leg.to.lat), la1 = Math.max(leg.from.lat, leg.to.lat);
            double lo0 = Math.min(leg.from.lon, leg.to.lon), lo1 = Math.max(leg.from.lon, leg.to.lon);
            if (pos != null) { la0 = Math.min(la0, pos[0]); la1 = Math.max(la1, pos[0]); lo0 = Math.min(lo0, pos[1]); lo1 = Math.max(lo1, pos[1]); }
            cLat = (la0 + la1) / 2; cLon = (lo0 + lo1) / 2;
            double cos = Math.cos(Math.toRadians(cLat));
            double spanX = Math.max((lo1 - lo0) * cos, 4) * 1.35, spanY = Math.max(la1 - la0, 4) * 1.3;
            double k = Math.min(mw / spanX, mh / spanY);
            kx = k * cos; ky = k; ox = mw / 2; oy = mh / 2;
        }
        private float X(double lon, double lat) { return (float) (ox + (lon - cLon) * kx); }
        private float Y(double lat) { return (float) (oy - (lat - cLat) * ky); }

        private void route(Canvas c, Trip.Airport a, Trip.Airport b, int color, boolean dashed) {
            path.reset();
            for (int i = 0; i <= 64; i++) {
                double[] q = gc(a.lat, a.lon, b.lat, b.lon, i / 64.0);
                if (i == 0) path.moveTo(X(q[1], q[0]), Y(q[0])); else path.lineTo(X(q[1], q[0]), Y(q[0]));
            }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(s(dashed ? 2.5f : 2)); p.setColor(color);
            p.setPathEffect(dashed ? new DashPathEffect(new float[]{s(10), s(8)}, 0) : null);
            c.drawPath(path, p);
            p.setPathEffect(null);
        }

        private void airport(Canvas c, Trip.Airport a, float mw, float mh, float off) {
            float x = X(a.lon, a.lat), y = Y(a.lat);
            p.setStyle(Paint.Style.FILL); p.setColor(INK); c.drawCircle(x, y, s(7), p);
            p.setColor(SEA); c.drawCircle(x, y, s(3), p);
            boolean left = x > mw * 0.62f;
            float tx = left ? x - off : x + off, ty = y < s(40) ? y + s(30) : y - s(10);
            Paint.Align al = left ? Paint.Align.RIGHT : Paint.Align.LEFT;
            halo(c, a.city, tx, ty, 23, al);
            text(c, a.city, tx, ty, 23, INK, true, al);
        }

        private void plane(Canvas c, double[] q) {
            float x = X(q[1], q[0]), y = Y(q[0]);
            // the heading as drawn on this map
            double[] ahead = dest(q[0], q[1], q[4], 50);
            float ang = (float) Math.toDegrees(Math.atan2(X(ahead[1], ahead[0]) - x, -(Y(ahead[0]) - y)));
            c.save();
            c.translate(x, y);
            c.rotate(ang);
            float u = s(2.1f);
            path.reset();
            path.moveTo(0, -14 * u);
            path.cubicTo(1.6f * u, -14 * u, 1.8f * u, -10 * u, 1.8f * u, -6 * u);
            path.lineTo(1.8f * u, -2.5f * u); path.lineTo(13 * u, 3.5f * u); path.lineTo(13 * u, 6 * u);
            path.lineTo(1.8f * u, 2.5f * u); path.lineTo(1.6f * u, 9 * u); path.lineTo(5 * u, 12 * u);
            path.lineTo(5 * u, 14 * u); path.lineTo(0, 12.5f * u); path.lineTo(-5 * u, 14 * u); path.lineTo(-5 * u, 12 * u);
            path.lineTo(-1.6f * u, 9 * u); path.lineTo(-1.8f * u, 2.5f * u); path.lineTo(-13 * u, 6 * u);
            path.lineTo(-13 * u, 3.5f * u); path.lineTo(-1.8f * u, -2.5f * u); path.lineTo(-1.8f * u, -6 * u);
            path.cubicTo(-1.8f * u, -10 * u, -1.6f * u, -14 * u, 0, -14 * u);
            path.close();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(s(4)); p.setColor(Color.argb(200, 0, 0, 0)); p.setStrokeJoin(Paint.Join.ROUND);
            c.drawPath(path, p);
            p.setStyle(Paint.Style.FILL); p.setColor(AMBER);
            c.drawPath(path, p);
            c.restore();
        }

        private void halo(Canvas c, String str, float x, float y, float size, Paint.Align al) {
            p.setTypeface(medium); p.setTextSize(s(size)); p.setTextAlign(al);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(s(5)); p.setColor(Color.argb(200, 10, 16, 30));
            c.drawText(str, x, y, p);
        }

        private void text(Canvas c, String str, float x, float y, float size, int color, boolean bold, Paint.Align al) {
            p.setStyle(Paint.Style.FILL); p.setColor(color); p.setTextSize(s(size)); p.setTextAlign(al);
            p.setTypeface(bold ? medium : Typeface.DEFAULT);
            c.drawText(str, x, y, p);
            p.setTypeface(Typeface.DEFAULT);
        }

        private float textWidth(String str, float size) { p.setTextSize(s(size)); p.setTypeface(Typeface.DEFAULT); return p.measureText(str); }
    }

    private static Trip.Leg prevLeg(Trip.Leg l) {
        List<Trip.Leg> legs = Trip.legs;
        for (int i = 1; i < legs.size(); i++) if (legs.get(i) == l) return legs.get(i - 1);
        return null;
    }

    /**
     * Where the plane is now: lat, lon, alt ft, speed kt, track, time of the report, and 1 if estimated.
     * Up to 2 minutes after a report it carries on along its heading; after that along the route to the airport,
     * stopping 20 km short until the next report.
     */
    private static double[] position(Trip.Leg leg, long now) {
        double[] f = leg.fix;
        if (f == null || !leg.departed() || leg.landed()) return null;
        double age = Math.max(0, now - f[5]);
        if (f[3] < 60 || f[2] <= 0) return new double[]{f[0], f[1], f[2], f[3], f[4], f[5], 0};
        double kmPerS = f[3] * 1.852 / 3600;
        if (age <= 120) {
            double[] q = dest(f[0], f[1], f[4], kmPerS * age);
            return new double[]{q[0], q[1], f[2], f[3], f[4], f[5], 0};
        }
        double left = km(f[0], f[1], leg.to.lat, leg.to.lon);
        double go = Math.min(kmPerS * age, Math.max(0, left - 20));
        double[] q = gc(f[0], f[1], leg.to.lat, leg.to.lon, left > 0 ? go / left : 1);
        double[] ahead = gc(f[0], f[1], leg.to.lat, leg.to.lon, left > 0 ? Math.min(1, (go + 5) / left) : 1);
        double trk = bearing(q[0], q[1], ahead[0], ahead[1]);
        return new double[]{q[0], q[1], f[2], f[3], trk, f[5], 1};
    }

    // --- earth ---
    private static final double R = 6371.0;

    static double km(double la1, double lo1, double la2, double lo2) {
        double a = Math.toRadians(la1), b = Math.toRadians(la2), dl = Math.toRadians(lo2 - lo1), dp = b - a;
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(a) * Math.cos(b) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    /** The point a fraction f of the way along the great circle. */
    static double[] gc(double la1, double lo1, double la2, double lo2, double f) {
        double p1 = Math.toRadians(la1), l1 = Math.toRadians(lo1), p2 = Math.toRadians(la2), l2 = Math.toRadians(lo2);
        double d = km(la1, lo1, la2, lo2) / R;
        if (d < 1e-9) return new double[]{la1, lo1};
        double A = Math.sin((1 - f) * d) / Math.sin(d), B = Math.sin(f * d) / Math.sin(d);
        double x = A * Math.cos(p1) * Math.cos(l1) + B * Math.cos(p2) * Math.cos(l2);
        double y = A * Math.cos(p1) * Math.sin(l1) + B * Math.cos(p2) * Math.sin(l2);
        double z = A * Math.sin(p1) + B * Math.sin(p2);
        return new double[]{Math.toDegrees(Math.atan2(z, Math.sqrt(x * x + y * y))), Math.toDegrees(Math.atan2(y, x))};
    }

    static double[] dest(double la, double lo, double brg, double dist) {
        double p1 = Math.toRadians(la), l1 = Math.toRadians(lo), t = Math.toRadians(brg), d = dist / R;
        double p2 = Math.asin(Math.sin(p1) * Math.cos(d) + Math.cos(p1) * Math.sin(d) * Math.cos(t));
        double l2 = l1 + Math.atan2(Math.sin(t) * Math.sin(d) * Math.cos(p1), Math.cos(d) - Math.sin(p1) * Math.sin(p2));
        return new double[]{Math.toDegrees(p2), Math.toDegrees(l2)};
    }

    static double bearing(double la1, double lo1, double la2, double lo2) {
        double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2), dl = Math.toRadians(lo2 - lo1);
        return (Math.toDegrees(Math.atan2(Math.sin(dl) * Math.cos(p2), Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl))) + 360) % 360;
    }

    static double bearing(Trip.Airport a, Trip.Airport b) { return bearing(a.lat, a.lon, b.lat, b.lon); }

    // --- words ---
    /** "21:47", or "Mon 14:35" when not today, in the TV's time zone. */
    private static String clock(long unix, long now) {
        if (unix <= 0) return "–";
        SimpleDateFormat day = new SimpleDateFormat("yyyyMMdd", Locale.UK); day.setTimeZone(TimeZone.getDefault());
        boolean today = day.format(new Date(unix * 1000)).equals(day.format(new Date(now * 1000)));
        SimpleDateFormat f = new SimpleDateFormat(today ? "HH:mm" : "EEE HH:mm", Locale.UK); f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(unix * 1000));
    }

    /** "Gaborone" from Africa/Gaborone: the TV's own zone, as people say it. */
    private static String zoneName() {
        String id = TimeZone.getDefault().getID();
        return id.contains("/") ? id.substring(id.lastIndexOf('/') + 1).replace('_', ' ') : "Local";
    }

    private static boolean changed(long t, long sched) { return t > 0 && Math.abs(t - sched) >= 5 * 60; }

    private static String dur(long s) {
        if (s < 60) return s + " s";
        long m = s / 60, hh = m / 60;
        return hh > 0 ? hh + " h " + (m % 60) + " min" : m + " min";
    }
}
