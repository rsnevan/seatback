package io.github.rsnevan.seatback;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The trip being followed, and everything known about it.
 *
 * A trip is typed as flight numbers with the date each leaves (the date where it leaves), and optionally the
 * final airport:  "ET729 21/12/2026, ET823 22/12/2026 to GBE". One flight number often makes several stops
 * under the same number (ET729 is Manchester - Geneva - Addis Ababa), so the legs are worked out from the
 * schedule: every leg of those flights on those dates, chained where one lands and the next leaves, up to the
 * final airport. Without one, the chain stops before a leg that would go back somewhere already visited.
 *
 * Times, status and the flown path come from Flightradar24's public feed (what its website uses; no key, so
 * it's polled gently). When that has no recent position the open ADS-B feeds adsb.lol and adsb.fi are asked
 * by callsign.
 */
final class Trip {
    static final class Airport {
        final String code, city; final double lat, lon; final int utcOffset;
        Airport(String code, String city, double lat, double lon, int utcOffset) {
            this.code = code; this.city = city; this.lat = lat; this.lon = lon; this.utcOffset = utcOffset;
        }
    }

    static final class Leg {
        final String flight, callsign; final Airport from, to; final long schedDep, schedArr;
        volatile long estDep, estArr, realDep, realArr;
        volatile String status = "";
        volatile String fr24Id;
        volatile boolean live;
        /** Flown path, oldest first: lat, lon, altitude ft, ground speed kt, track deg, unix s. */
        volatile List<double[]> trail = new ArrayList<>();
        /** The newest position from any source, same layout. */
        volatile double[] fix;

        Leg(String flight, String callsign, Airport from, Airport to, long schedDep, long schedArr) {
            this.flight = flight; this.callsign = callsign; this.from = from; this.to = to;
            this.schedDep = schedDep; this.schedArr = schedArr;
        }
        String key() { return flight + from.code + to.code + schedDep; }
        long dep() { return realDep > 0 ? realDep : estDep > 0 ? estDep : schedDep; }
        long arr() { return realArr > 0 ? realArr : estArr > 0 ? estArr : schedArr; }
        boolean departed() { return realDep > 0 || live || fix != null; }
        boolean landed() { return realArr > 0; }
    }

    /** One flight number and the local date it leaves. */
    static final class Want { final String flight; final int y, m, d; Want(String f, int y, int m, int d) { flight = f; this.y = y; this.m = m; this.d = d; } }

    // ------------------------------------------------------------------------------------------------------

    private static final String PREFS = "trip";
    static volatile String text = "";
    static volatile List<Want> wants = new ArrayList<>();
    static volatile String finalStop;
    static volatile List<Leg> legs = new ArrayList<>();
    static volatile boolean loaded;
    static volatile String problem;

    /** How long after the last landing the green button keeps working, then hands itself back to the TV. */
    static final long KEEP_AFTER_LANDING = 6 * 3600;

    static void load(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        parse(p.getString("trip", ""));
    }

    /** Sets the trip from what was typed; returns a reason if it can't be read, else null. */
    static String set(Context c, String typed) {
        String why = parse(typed);
        if (why != null) return why;
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("trip", text).apply();
        legs = new ArrayList<>();
        loaded = false;
        problem = null;
        return null;
    }

    private static final Pattern FLIGHT = Pattern.compile("([A-Z0-9]{2})\\s*(\\d{1,4})\\s+(\\d{1,2})/(\\d{1,2})/(\\d{4})");
    private static final Pattern TO = Pattern.compile("\\bTO\\s+([A-Z]{3})\\b");

    private static String parse(String typed) {
        String s = typed == null ? "" : typed.trim().toUpperCase(Locale.ROOT);
        List<Want> w = new ArrayList<>();
        Matcher m = FLIGHT.matcher(s);
        while (m.find()) w.add(new Want(m.group(1) + m.group(2), Integer.parseInt(m.group(5)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(3))));
        if (!s.isEmpty() && w.isEmpty()) return "Type flights like: ET729 21/12/2026, ET823 22/12/2026 to GBE";
        Matcher t = TO.matcher(s);
        text = s;
        wants = w;
        finalStop = t.find() ? t.group(1) : null;
        return null;
    }

    static boolean hasTrip() { return !wants.isEmpty(); }

    /** The green button works while a trip is set and not long over. */
    static boolean active() {
        if (wants.isEmpty()) return false;
        List<Leg> l = legs;
        long now = System.currentTimeMillis() / 1000;
        if (!l.isEmpty()) {
            Leg last = l.get(l.size() - 1);
            if (last.landed()) return now < last.realArr + KEEP_AFTER_LANDING;
            return now < last.arr() + 2 * 86400;   // a big delay, or a feed that never says it landed
        }
        Want last = wants.get(wants.size() - 1);   // not looked up yet: until 3 days after the last date
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(last.y, last.m - 1, last.d);
        return now < c.getTimeInMillis() / 1000 + 3 * 86400;
    }

    /** The leg to show: the first not yet landed (in the air, or the next to leave); the last when all are in. */
    static Leg current() {
        List<Leg> l = legs;
        if (l.isEmpty()) return null;
        for (Leg x : l) if (!x.landed()) return x;
        return l.get(l.size() - 1);
    }

    static boolean allLanded() {
        List<Leg> l = legs;
        return !l.isEmpty() && l.get(l.size() - 1).landed();
    }

    // ------------------------------------------------------------------------------------------------------

    /** Blocking; call off the main thread. */
    static synchronized void refresh() {
        List<Want> w = wants;
        if (w.isEmpty()) return;
        try {
            Map<String, Leg> old = new LinkedHashMap<>();
            for (Leg l : legs) old.put(l.key(), l);
            List<Leg> found = new ArrayList<>();
            Map<String, List<JSONObject>> lists = new LinkedHashMap<>();
            for (Want x : w) if (!lists.containsKey(x.flight)) lists.put(x.flight, list(x.flight, w));
            for (Want x : w) {
                for (JSONObject item : lists.get(x.flight)) {
                    Leg l = leg(item, x);
                    if (l == null) continue;
                    Leg had = old.get(l.key());
                    if (had != null) { times(had, item); found.add(had); } else { times(l, item); found.add(l); }
                }
            }
            found.sort((a, b) -> Long.compare(a.schedDep, b.schedDep));
            legs = chain(found);
            loaded = true;
            problem = legs.isEmpty() ? "No flights found for " + text : null;
        } catch (Exception e) {
            Log.w("Seatback", "schedule: " + e);
            if (!loaded) problem = "Can't reach the flight data yet";
        }
        Leg c = current();
        if (c == null || c.landed()) return;
        if (c.fr24Id != null) {
            try { track(c); } catch (Exception e) { Log.w("Seatback", "track: " + e); }
        }
        if (c.live) {
            double[] f = c.fix;
            long now = System.currentTimeMillis() / 1000;
            if (f == null || now - (long) f[5] > 90) {
                for (String base : new String[]{"https://api.adsb.lol/v2/callsign/", "https://opendata.adsb.fi/api/v2/callsign/"}) {
                    try { if (adsb(c, base + c.callsign)) break; } catch (Exception e) { Log.w("Seatback", "adsb: " + e); }
                }
            }
        }
    }

    /** From the first leg, each next leg leaves where the last landed, after it landed. */
    private static List<Leg> chain(List<Leg> all) {
        List<Leg> out = new ArrayList<>();
        if (all.isEmpty()) return out;
        List<String> visited = new ArrayList<>();
        Leg last = null;
        for (Leg l : all) {
            if (last != null) {
                if (!l.from.code.equals(last.to.code) || l.schedDep < last.schedArr) continue;
                if (finalStop == null && visited.contains(l.to.code)) break;
            }
            out.add(l);
            visited.add(l.from.code);
            last = l;
            if (l.to.code.equals(finalStop)) break;
        }
        return out;
    }

    /** Every listed leg of one flight number around the wanted dates (the list is newest first, in pages). */
    private static List<JSONObject> list(String flight, List<Want> w) throws Exception {
        long earliest = Long.MAX_VALUE;
        for (Want x : w) {
            if (!x.flight.equals(flight)) continue;
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(x.y, x.m - 1, x.d);
            earliest = Math.min(earliest, c.getTimeInMillis() / 1000 - 86400);
        }
        List<JSONObject> out = new ArrayList<>();
        for (int page = 1; page <= 6; page++) {
            JSONObject r = new JSONObject(get("https://api.flightradar24.com/common/v1/flight/list.json?query=" + flight
                + "&fetchBy=flight&page=" + page + "&limit=25")).getJSONObject("result").getJSONObject("response");
            JSONArray data = r.optJSONArray("data");
            if (data == null) break;
            boolean older = false;
            for (int i = 0; i < data.length(); i++) {
                JSONObject x = data.getJSONObject(i);
                out.add(x);
                long sd = x.getJSONObject("time").getJSONObject("scheduled").optLong("departure");
                if (sd > 0 && sd < earliest) older = true;
            }
            JSONObject pg = r.optJSONObject("page");
            if (older || pg == null || !pg.optBoolean("more")) break;
        }
        return out;
    }

    /** A leg from a list item, if it leaves on the wanted local date. */
    private static Leg leg(JSONObject x, Want w) {
        try {
            JSONObject ap = x.getJSONObject("airport");
            Airport from = airport(ap.optJSONObject("origin")), to = airport(ap.optJSONObject("destination"));
            if (from == null || to == null) return null;
            JSONObject sch = x.getJSONObject("time").getJSONObject("scheduled");
            long sd = sch.optLong("departure"), sa = sch.optLong("arrival");
            if (sd <= 0) return null;
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.setTimeInMillis((sd + from.utcOffset) * 1000L);
            if (c.get(Calendar.YEAR) != w.y || c.get(Calendar.MONTH) + 1 != w.m || c.get(Calendar.DAY_OF_MONTH) != w.d) return null;
            String cs = x.getJSONObject("identification").optString("callsign", "");
            if (cs.isEmpty() || cs.equals("null")) {
                JSONObject al = x.optJSONObject("airline");
                JSONObject code = al == null ? null : al.optJSONObject("code");
                String icao = code == null ? "" : code.optString("icao", "");
                cs = (icao.length() == 3 ? icao : w.flight.substring(0, 2)) + w.flight.substring(2);
            }
            return new Leg(w.flight, cs, from, to, sd, sa);
        } catch (Exception e) { return null; }
    }

    private static Airport airport(JSONObject a) {
        if (a == null) return null;
        JSONObject code = a.optJSONObject("code"), pos = a.optJSONObject("position"), tz = a.optJSONObject("timezone");
        if (code == null || pos == null) return null;
        JSONObject region = pos.optJSONObject("region");
        String city = region == null ? "" : region.optString("city", "");
        if (city.isEmpty()) city = a.optString("name", code.optString("iata"));
        return new Airport(code.optString("iata"), city, pos.optDouble("latitude"), pos.optDouble("longitude"),
            tz == null ? 0 : tz.optInt("offset"));
    }

    private static void times(Leg l, JSONObject item) {
        apply(l, item.optJSONObject("time"));
        JSONObject st = item.optJSONObject("status");
        if (st != null) { l.live = st.optBoolean("live"); l.status = st.optString("text"); }
        JSONObject id = item.optJSONObject("identification");
        String fid = id == null ? null : id.optString("id", null);
        if (fid != null && !fid.equals("null") && !fid.isEmpty()) l.fr24Id = fid;
    }

    /** The live flight's flown path and fresh times. */
    private static void track(Leg l) throws Exception {
        JSONObject j = new JSONObject(get("https://data-live.flightradar24.com/clickhandler/?version=1.5&flight=" + l.fr24Id));
        apply(l, j.optJSONObject("time"));
        JSONObject st = j.optJSONObject("status");
        if (st != null) { l.live = st.optBoolean("live"); l.status = st.optString("text"); }
        JSONArray tr = j.optJSONArray("trail");
        if (tr == null || tr.length() == 0) return;
        List<double[]> pts = new ArrayList<>();
        for (int i = tr.length() - 1; i >= 0; i--) {   // newest first in the feed
            JSONObject p = tr.getJSONObject(i);
            pts.add(new double[]{p.getDouble("lat"), p.getDouble("lng"), p.optDouble("alt"), p.optDouble("spd"),
                p.optDouble("hd"), p.getLong("ts")});
        }
        l.trail = pts;
        double[] newest = pts.get(pts.size() - 1);
        if (l.fix == null || newest[5] >= l.fix[5]) l.fix = newest;
    }

    private static boolean adsb(Leg l, String url) throws Exception {
        JSONObject j = new JSONObject(get(url));
        JSONArray ac = j.optJSONArray("ac");
        if (ac == null || ac.length() == 0) return false;
        JSONObject a = ac.getJSONObject(0);
        if (!a.has("lat")) return false;
        long now = j.optLong("now", System.currentTimeMillis()) / 1000;
        long ts = now - Math.round(a.optDouble("seen_pos", a.optDouble("seen", 0)));
        double alt = a.opt("alt_baro") instanceof Number ? a.getDouble("alt_baro") : 0;   // "ground" when on the ground
        double[] f = {a.getDouble("lat"), a.getDouble("lon"), alt, a.optDouble("gs"), a.optDouble("track"), ts};
        if (l.fix == null || f[5] > l.fix[5]) {
            l.fix = f;
            List<double[]> t = new ArrayList<>(l.trail);
            t.add(f);
            l.trail = t;
        }
        return true;
    }

    private static void apply(Leg l, JSONObject t) {
        if (t == null) return;
        JSONObject real = t.optJSONObject("real"), est = t.optJSONObject("estimated"), other = t.optJSONObject("other");
        if (real != null) { l.realDep = real.optLong("departure"); l.realArr = real.optLong("arrival"); }
        if (est != null) { l.estDep = est.optLong("departure"); l.estArr = est.optLong("arrival"); }
        if (other != null && other.optLong("eta") > 0 && l.realArr == 0) l.estArr = other.optLong("eta");
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12; TV) AppleWebKit/537.36 Chrome/131 Safari/537.36");
        c.setRequestProperty("Accept", "application/json");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally { c.disconnect(); }
    }
}
