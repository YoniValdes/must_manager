package com.jhonny.mustmanager;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Apagón: desde cuándo no hay corriente de la calle (o cuándo volvió).
 *
 * Quien decide es GridDetector, alimentado SIEMPRE con las lecturas guardadas en la base de datos
 * (en directo, una cada ~10 s; al arrancar, todas las que aún no ha visto). Cada llegada y cada corte se
 * guarda en la tabla grid_events (la gráfica los lee de ahí) y aquí se lleva el estado para la pantalla
 * y el widget, en SharedPreferences para que sobreviva a cerrar la app. Así la gráfica, el aviso,
 * "Sin corriente" y el widget dicen siempre lo mismo (30-dic-2026; antes eran dos reglas distintas).
 *
 * Estados (los que espera index.html en {type:"grid"}):
 *   ""        nada sabido todavía (recién instalada)
 *   "on"      hay corriente
 *   "out"     apagón desde since; lastSeen > 0 si cayó durante un hueco (app cerrada): entre lastSeen y since
 *   "back"    volvió en back tras el apagón que empezó en since (se enseña unas horas); backApprox = "como
 *             muy tarde" (se notó al anochecer o tras un hueco)
 *   "unknown" hay apagón, pero no se puede saber desde cuándo
 */
final class GridWatch {

    private static final String PREFS = "grid";
    static final long GAP_MS = GridDetector.GAP_MS;
    /** Cuánto se ve "Volvió la corriente" (la red suele durar unas 3 h). */
    static final long BACK_SHOW_MS = 3 * 3600000L;
    /** La primera vez (o tras actualizar desde la 0.25) se repasa como mucho este historial. */
    private static final long FIRST_MS = 40 * 24 * 3600000L;
    /** La Habana, si el usuario puso las horas de sol a mano (para la altura del sol vale toda Cuba). */
    private static final double DEF_LAT = 23.133, DEF_LON = -82.383;

    private final SharedPreferences p;
    private final ReadingStore store;
    private final GridDetector det;
    private String state;
    private long since, lastSeen, back, onSince, lastReading, fedUntil;
    private boolean backApprox;
    private int lastSoc, onSoc;
    private volatile boolean busy;

    GridWatch(Context ctx) {
        p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        store = ReadingStore.get(ctx);
        state = p.getString("state", "");
        since = p.getLong("since", 0);
        lastSeen = p.getLong("lastSeen", 0);
        back = p.getLong("back", 0);
        backApprox = p.getBoolean("backApprox", false);
        onSince = p.getLong("onSince", 0);
        onSoc = p.getInt("onSoc", 0);
        lastReading = p.getLong("lastReading", 0);
        lastSoc = p.getInt("lastSoc", 0);
        fedUntil = p.getLong("fedUntil", 0);
        Settings s = Settings.load(ctx);
        Object[] place = Settings.findPlace(s.place);
        double lat = place != null ? (Double) place[2] : DEF_LAT, lon = place != null ? (Double) place[3] : DEF_LON;
        // Desde dónde seguir: lo último que se sabe (el último cambio guardado o, si no hay, el estado viejo).
        Boolean on = null;
        long[] last = store.lastGridEvent();
        if (last != null) on = last[1] == 1;
        else if ("on".equals(state) || "back".equals(state)) on = Boolean.TRUE;
        else if ("out".equals(state)) on = Boolean.FALSE;
        if (fedUntil == 0) {
            fedUntil = System.currentTimeMillis() - FIRST_MS; // primera vez: todo el historial
            on = null;
        }
        det = new GridDetector(s.panelsW, lat, lon, Settings.toMinutes(s.sunrise), Settings.toMinutes(s.sunset), on);
    }

    /** Al arrancar el servicio: repasa en segundo plano las lecturas que el detector aún no ha visto. */
    void startCatchUp() {
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    catchUp(System.currentTimeMillis());
                } finally {
                    busy = false;
                }
            }
        }, "grid-catchup").start();
    }

    /** En cada lectura: pasa al detector las filas nuevas y devuelve los cambios (vacío si aún está repasando). */
    List<GridDetector.Event> onReading(long now) {
        if (busy) return new ArrayList<GridDetector.Event>();
        return catchUp(now);
    }

    long onSince() {
        return onSince;
    }

    int onSoc() {
        return onSoc;
    }

    private synchronized List<GridDetector.Event> catchUp(long now) {
        List<GridDetector.Event> all = new ArrayList<GridDetector.Event>();
        Cursor c = null;
        try {
            c = store.readingsAfter(fedUntil);
            while (c.moveToNext()) {
                long ts = c.getLong(0);
                double w = c.getDouble(1);
                int soc = c.getInt(2);
                expireBack(ts);
                if (lastReading > 0 && ts - lastReading > GAP_MS && "out".equals(state) && soc >= lastSoc + 3) {
                    setUnknown(); // durante el hueco la batería se cargó: pudo volver la red e irse. La hora ya no vale.
                }
                for (GridDetector.Event e : det.feed(ts, w)) {
                    apply(e, soc);
                    all.add(e);
                }
                fedUntil = ts;
                lastReading = ts;
                lastSoc = soc;
            }
        } catch (RuntimeException e) {
            // Un fallo leyendo la base de datos no debe cortar la monitorización.
        } finally {
            if (c != null) c.close();
        }
        expireBack(now);
        if (state.isEmpty() && det.on() != null) {
            if (det.on()) state = "on";
            else setUnknown(); // descargando sin ninguna llegada de la red en el historial
        }
        save();
        return all;
    }

    private void apply(GridDetector.Event e, int soc) {
        try {
            store.insertGridEvent(e);
        } catch (RuntimeException ignored) {
        }
        if (e.back) {
            if ("out".equals(state)) {
                state = "back";
                back = e.t;
                backApprox = e.approx;
            } else {
                state = "on"; // tras "unknown" no hay duración que contar
                since = 0;
            }
            lastSeen = 0;
            onSince = e.t;
            onSoc = soc;
        } else {
            state = "out";
            since = e.t;
            lastSeen = e.t - e.prevT > GAP_MS ? e.prevT : 0; // cayó en un hueco: entre lastSeen y since
            back = 0;
        }
    }

    /** El usuario dice en la pantalla que ya volvió la corriente (botón "¿Ya volvió?"). */
    synchronized void markBack(long now, int soc) {
        if (Boolean.TRUE.equals(det.on())) return;
        det.forceOn();
        apply(new GridDetector.Event(now, true, "manual", now, false), soc);
        save();
    }

    /**
     * Estado para la página: {type:"grid", state, since, lastSeen, back, backApprox}. Lee lo guardado (sin
     * escribir nada, para no pisar lo que lleva el servicio).
     */
    static JSONObject json(Context ctx, long now) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String st = p.getString("state", "");
        long back = p.getLong("back", 0);
        if (st.isEmpty() || ("back".equals(st) && now - back > BACK_SHOW_MS)) st = "on";
        JSONObject o = new JSONObject();
        try {
            o.put("type", "grid").put("state", st).put("since", p.getLong("since", 0))
                .put("lastSeen", p.getLong("lastSeen", 0)).put("back", back).put("backApprox", p.getBoolean("backApprox", false));
        } catch (JSONException ignored) {
        }
        return o;
    }

    /** "Ya volvió" con el servicio parado (no hay nadie que lleve el estado en memoria): se escribe directamente. */
    static void markBackOffline(Context ctx, long now) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String st = p.getString("state", "");
        if ("on".equals(st) || "back".equals(st)) return;
        try {
            ReadingStore.get(ctx).insertGridEvent(new GridDetector.Event(now, true, "manual", now, false));
        } catch (RuntimeException ignored) {
        }
        p.edit().putString("state", "out".equals(st) ? "back" : "on").putLong("back", now).putBoolean("backApprox", false)
            .putLong("lastSeen", 0).putLong("onSince", now).apply();
    }

    /** Línea corta para el widget, o null si no hay nada que contar. {texto, 1 = rojo / 0 = azul}. */
    static Object[] widgetLine(Context ctx, long now) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String st = p.getString("state", "");
        long since = p.getLong("since", 0), lastSeen = p.getLong("lastSeen", 0), back = p.getLong("back", 0);
        SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.getDefault());
        if ("unknown".equals(st)) return new Object[]{"⚡ Sin corriente · hora desconocida", 1};
        if ("out".equals(st) && since > 0) {
            String dur = duration(now - since);
            return new Object[]{lastSeen > 0 ? "⚡ Sin corriente · al menos " + dur
                : "⚡ Sin corriente desde las " + clock.format(new Date(since)) + " · " + dur, 1};
        }
        if ("back".equals(st) && back > 0 && now - back <= BACK_SHOW_MS) {
            return new Object[]{"🔌 Volvió la corriente " + (p.getBoolean("backApprox", false) ? "antes de" : "a")
                + " las " + clock.format(new Date(back)), 0};
        }
        return null;
    }

    // ------------------------------------------------------------------ utilidades

    private void setUnknown() {
        state = "unknown";
        since = 0;
        lastSeen = 0;
        back = 0;
    }

    private void expireBack(long now) {
        if ("back".equals(state) && now - back > BACK_SHOW_MS) {
            state = "on";
            since = 0;
            back = 0;
        }
    }

    private void save() {
        p.edit().putString("state", state).putLong("since", since).putLong("lastSeen", lastSeen).putLong("back", back)
            .putBoolean("backApprox", backApprox).putLong("onSince", onSince).putInt("onSoc", onSoc)
            .putLong("lastReading", lastReading).putInt("lastSoc", lastSoc).putLong("fedUntil", fedUntil).apply();
    }

    private static String duration(long ms) {
        long m = Math.max(0, Math.round(ms / 60000.0));
        return m >= 60 ? (m / 60) + " h " + (m % 60 < 10 ? "0" : "") + (m % 60) + " min" : m + " min";
    }
}
