package app.morphe.extension.chmate;

import android.content.Context;
import android.text.Html;
import android.text.Spanned;
import org.json.JSONArray;
import org.json.JSONObject;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/** Reserves setting-2 replies and applies ChMate's native own-post bit when the row arrives. */
final class PendingOwnPostMarks {
    private static final String PREFS = "haiagaru_pending_own_post_marks";
    private static final String KEY = "pending_v2";
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int MAX_PENDING = 32;

    static boolean hasPending(Context context) {
        if (context == null) return false;
        JSONArray pending = read(context);
        for (int i = 0; i < pending.length(); i++) {
            JSONObject item = pending.optJSONObject(i);
            if (item != null && !expired(item) && item.optBoolean("confirmed", false)) return true;
        }
        return false;
    }

    static void reserve(Context context, String thread, String body, int baseline) {
        if (context == null || thread == null || body == null || body.trim().isEmpty() || baseline < 0) return;
        synchronized (PendingOwnPostMarks.class) {
            JSONArray pending = read(context);
            JSONArray next = new JSONArray();
            for (int i = 0; i < pending.length(); i++) {
                JSONObject item = pending.optJSONObject(i);
                if (item == null || expired(item)) continue;
                if (same(item, thread, body)) continue;
                next.put(item);
            }
            JSONObject item = new JSONObject();
            try {
                item.put("thread", thread);
                item.put("body", body);
                item.put("baseline", Math.max(0, baseline));
                item.put("created", System.currentTimeMillis());
                item.put("confirmed", false);
                next.put(item);
            } catch (org.json.JSONException ignored) { return; }
            while (next.length() > MAX_PENDING) next.remove(0);
            write(context, next);
            android.util.Log.i("Haiagaru.Posting", "Own-post reservation stored; baseline=" + baseline);
        }
    }

    /** Enable matching only after ChMate's native success bookkeeping has completed. */
    static void confirm(Context context, String thread, String body) {
        if (context == null || thread == null || body == null) return;
        synchronized (PendingOwnPostMarks.class) {
            JSONArray pending = read(context);
            boolean changed = false;
            for (int i = 0; i < pending.length(); i++) {
                JSONObject item = pending.optJSONObject(i);
                if (item == null || expired(item) || !same(item, thread, body)) continue;
                try {
                    item.put("confirmed", true);
                    changed = true;
                } catch (org.json.JSONException ignored) { }
            }
            if (changed) {
                write(context, pending);
                android.util.Log.i("Haiagaru.Posting", "Own-post reservation confirmed by native post success");
            }
        }
    }

    static void discard(Context context, String thread, String body) {
        if (context == null || thread == null || body == null) return;
        synchronized (PendingOwnPostMarks.class) {
            JSONArray pending = read(context);
            JSONArray next = new JSONArray();
            for (int i = 0; i < pending.length(); i++) {
                JSONObject item = pending.optJSONObject(i);
                if (item == null || expired(item)) continue;
                if (same(item, thread, body)) continue;
                next.put(item);
            }
            write(context, next);
        }
    }

    static void apply(Context context, String thread, Object index, java.util.List<?> responses,
                      String version) {
        if (context == null || thread == null || index == null || responses == null || responses.isEmpty()) return;
        synchronized (PendingOwnPostMarks.class) {
            JSONArray pending = read(context);
            if (pending.length() == 0) return;
            JSONArray keep = new JSONArray();
            Set<Integer> claimed = new HashSet<>();
            boolean changed = false;
            for (int i = 0; i < pending.length(); i++) {
                JSONObject item = pending.optJSONObject(i);
                if (item == null || expired(item)) { changed = true; continue; }
                if (!BackgroundPostingUi.sameThread(item.optString("thread"), thread)) {
                    keep.put(item);
                    continue;
                }
                if (!item.optBoolean("confirmed", false)) {
                    keep.put(item);
                    continue;
                }
                int baseline = item.optInt("baseline", 0);
                android.util.Log.i("Haiagaru.Posting", "Checking reserved own-post on refresh; baseline="
                        + baseline + ", responses=" + responses.size());
                String submitted = normalize(item.optString("body"));
                boolean marked = false;
                for (Object response : responses) try {
                    int number = ExtraQuickFilters.number(response);
                    if (number <= baseline || claimed.contains(number)) continue;
                    String body = (String) ResponseArchiveEntry.field(response,
                            version.contains("191") ? "c" : version.contains("226") ? "d" : "h");
                    if (!submitted.equals(normalize(body))) continue;
                    int flags = readFlags(index, number, version);
                    if ((flags & 1) == 0) writeFlags(index, number, flags | 1, version);
                    android.util.Log.i("Haiagaru.Posting", "Reserved own-post matched and marked: " + number);
                    claimed.add(number);
                    marked = true;
                    break;
                } catch (ReflectiveOperationException | RuntimeException error) {
                    // One malformed row must not discard the remaining reservation.
                    android.util.Log.w("Haiagaru.Posting", "Could not inspect refreshed response for own-post match", error);
                } catch (Exception error) {
                    android.util.Log.w("Haiagaru.Posting", "Native own-post flag update failed", error);
                }
                if (marked) changed = true;
                else keep.put(item);
            }
            if (changed) write(context, keep);
        }
    }

    private static int readFlags(Object index, int number, String version) throws Exception {
        String name = version.contains("191") ? "d" : version.contains("226") ? "a" : "b";
        Method method = index.getClass().getMethod(name, int.class);
        method.setAccessible(true);
        return ((Number) method.invoke(index, number)).intValue();
    }

    private static void writeFlags(Object index, int number, int flags, String version) throws Exception {
        if (version.contains("226")) {
            Method method = index.getClass().getMethod("d", int[].class, int.class, int.class);
            method.setAccessible(true);
            method.invoke(index, new int[]{number}, 1, flags & 1);
            if ((readFlags(index, number, version) & 1) != (flags & 1))
                throw new IllegalStateException("ChMate own-post flag did not stick");
            return;
        }
        if (version.contains("191") || version.contains("242")) {
            Method method = index.getClass().getMethod("e", int[].class, int.class, int.class);
            method.setAccessible(true);
            method.invoke(index, new int[]{number}, 1, flags & 1);
            return;
        }
        try {
            Method method = index.getClass().getMethod("c", int.class, int.class);
            method.setAccessible(true);
            method.invoke(index, number, flags);
            if ((readFlags(index, number, version) & 1) != 0) return;
            // Some native index implementations expose a mask based mutator instead.
            method.invoke(index, number, flags & ~1);
        } catch (NoSuchMethodException unavailable) { /* Try the batch setter below. */ }
        Method batch = index.getClass().getMethod("e", int[].class, int.class, int.class);
        batch.setAccessible(true);
        batch.invoke(index, new int[]{number}, 1, 1);
        if ((readFlags(index, number, version) & 1) == 0)
            throw new IllegalStateException("ChMate own-post flag did not stick");
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String html = value.replaceAll("(?i)<br\\s*/?>", "\n");
        Spanned parsed = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY);
        return parsed.toString().replace('\u00a0', ' ').replace('\u3000', ' ')
                .replaceAll("[\\s\\u200b]+", " ").trim();
    }

    private static boolean same(JSONObject item, String thread, String body) {
        return BackgroundPostingUi.sameThread(item.optString("thread"), thread)
                && item.optString("body").equals(body);
    }

    private static boolean expired(JSONObject item) {
        long created = item.optLong("created", 0);
        return created <= 0 || System.currentTimeMillis() - created > MAX_AGE_MS;
    }

    private static JSONArray read(Context context) {
        try { return new JSONArray(prefs(context).getString(KEY, "[]")); }
        catch (Exception ignored) { return new JSONArray(); }
    }

    private static void write(Context context, JSONArray pending) {
        prefs(context).edit().putString(KEY, pending.toString()).apply();
    }

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private PendingOwnPostMarks() { }
}
