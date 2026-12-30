package com.jhonny.mustmanager;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;

/**
 * Detecta cuándo llega y cuándo se va la corriente de la calle mirando solo la potencia de la batería.
 * Se alimenta con las lecturas GUARDADAS (una cada ~10 s), en orden, tanto en directo como al repasar
 * el historial: así la gráfica, el aviso y el widget siempre dicen lo mismo.
 *
 * Reglas (probadas con 30 días de lecturas reales de diciembre de 2026, ver CLAUDE.md):
 *   LLEGA la red si...
 *   - de noche la batería carga (> 150 W) o está en reposo (≥ −15 W): sin red el inversor siempre gasta
 *     ~30 W, así que el reposo de noche solo puede ser la red con la batería llena;
 *   - de día carga bastante más de lo que puede dar el sol a esa hora ("sol imposible", con la altura del sol);
 *   - de día, SALTO: en una sola lectura sube ≥ 400 W, queda cargando y plana (±30 W) durante 1 min, y no
 *     vuelve a caer de golpe en 20 min (si cae, era un aparato que se apagó con el sol dando de lleno).
 *     La hora que se marca es la del salto.
 *   SE VA la red si...
 *   - la batería descarga (< −100 W) durante 1 min;
 *   - pasa de reposo a −15…−100 W durante 1 min: es el consumo propio del inversor ya sin red, antes de que
 *     alguien cambie el transfer manual (casa de Jhonny) o con la batería llena;
 *   - cargando con la red, cae de golpe ≥ 300 W y no se recupera (sigue cargando solo con el sol).
 *   El corte se marca en la primera lectura de −15…−100 W si la hubo justo antes (el momento real del corte).
 *
 * Una lectura se decide cuando ya hay 1 min de lecturas detrás (para ver si el cambio se mantiene).
 * Clase sin nada de Android para poder probarla en el PC (tools/GridDetectorTest.java).
 */
public final class GridDetector {

    public static final long LOOK_MS = 60000L;          // lecturas de después que se miran para decidir
    public static final long GAP_MS = 5 * 60000L;       // más tiempo sin lecturas = hueco (app cerrada)
    public static final long CONFIRM_MS = 20 * 60000L;  // de día, cuánto debe mantenerse un salto
    static final long STEP_MS = 30000L;                  // dos lecturas "seguidas"
    static final double NIGHT_CHARGE_W = 150, NIGHT_IDLE_W = -15;
    static final double JUMP_W = 400, JUMP_KEEP_W = 300, JUMP_MIN_W = 300, FLAT_W = 60, JUMP_FALL_W = 250;
    static final double SOLAR_MARGIN_W = 150, SOLAR_K = 1.15, SOLAR_REF_ELEV = 43; // 100 % al mediodía de diciembre en Cuba
    static final double DIS_W = -100, IDLE_W = -15, WAS_IDLE_W = -5;
    static final double DROP_W = 300, DROP_KEEP_W = 250, DROP_FROM_W = 200;
    static final long RUN_MAX_MS = 3 * 60000L;

    /** Llegada (back = true) o corte de la red. */
    public static final class Event {
        public final long t;          // hora del cambio (ms)
        public final boolean back;
        public final String why;
        public final long prevT;      // lectura anterior: si queda a más de GAP_MS, el cambio cayó en un hueco
        public final boolean approx;  // la hora es "como muy tarde" (hueco o se notó al anochecer)

        Event(long t, boolean back, String why, long prevT, boolean approx) {
            this.t = t;
            this.back = back;
            this.why = why;
            this.prevT = prevT;
            this.approx = approx;
        }
    }

    private final double panelsW, lat, lon;
    private final int riseMin, setMin;
    private final ArrayDeque<double[]> buf = new ArrayDeque<double[]>();
    /** null = aún no se sabe; true = hay red. */
    private Boolean on;
    private long prevT = -1, lastT = -1;
    private double prevW;
    private boolean pend;
    private long pendT;
    private double pendBase;
    private long runStart; // primera lectura del tramo actual de −15…−100 W (0 = ninguno)

    /**
     * @param lat,lon  lugar para la altura del sol (NaN = sin la regla "sol imposible")
     * @param riseMin,setMin amanecer y atardecer en minutos del día (hora local)
     */
    public GridDetector(double panelsW, double lat, double lon, int riseMin, int setMin, Boolean on) {
        this.panelsW = panelsW;
        this.lat = lat;
        this.lon = lon;
        this.riseMin = riseMin;
        this.setMin = setMin;
        this.on = on;
    }

    public Boolean on() {
        return on;
    }

    /** Hora de la última lectura recibida (-1 si ninguna). */
    public long lastT() {
        return lastT;
    }

    /** El usuario dice que ya volvió (botón "¿Ya volvió?"). */
    public void forceOn() {
        on = Boolean.TRUE;
        pend = false;
    }

    /** Siguiente lectura guardada (en orden). Devuelve los cambios que ya se pueden afirmar. */
    public List<Event> feed(long t, double w) {
        List<Event> ev = new ArrayList<Event>();
        if (lastT >= 0 && t <= lastT) return ev; // repetida o desordenada
        if (lastT >= 0 && t - lastT > GAP_MS) {
            while (!buf.isEmpty()) evalFirst(ev); // lo de antes del hueco, con lo que haya
        }
        buf.addLast(new double[]{t, w});
        lastT = t;
        while (!buf.isEmpty() && t - buf.peekFirst()[0] > LOOK_MS) evalFirst(ev);
        return ev;
    }

    private void evalFirst(List<Event> ev) {
        double[] r = buf.removeFirst();
        long rt = (long) r[0];
        double rw = r[1];
        if (prevT < 0) {
            prevT = rt;
            prevW = rw;
            return;
        }
        if (rt - prevT > GAP_MS) pend = false; // tras un hueco no se confirma nada a medias
        // Ventana: esta lectura y las del minuto siguiente.
        double mn = rw, mx = rw;
        int n = 1;
        for (Iterator<double[]> it = buf.iterator(); it.hasNext(); ) {
            double[] x = it.next();
            if (x[0] - rt > LOOK_MS) break;
            mn = Math.min(mn, x[1]);
            mx = Math.max(mx, x[1]);
            n++;
        }
        if (n >= 4) decide(ev, rt, rw, mn, mx);
        // Tramo de −15…−100 W (consumo del inversor sin red), para marcar el corte en su primera lectura.
        if (rw >= DIS_W && rw <= IDLE_W) {
            if (runStart == 0) runStart = rt;
        } else {
            runStart = 0;
        }
        prevT = rt;
        prevW = rw;
    }

    private void decide(List<Event> ev, long rt, double rw, double mn, double mx) {
        boolean night = isNight(rt);
        boolean step = rt - prevT <= STEP_MS;
        if (!Boolean.TRUE.equals(on)) {
            String why = null;
            if (night && mn > NIGHT_CHARGE_W) why = "noche carga";
            else if (night && mn >= NIGHT_IDLE_W && mx <= NIGHT_CHARGE_W) why = "noche reposo";
            else if (rw - prevW >= JUMP_W && step && mn >= Math.max(JUMP_MIN_W, prevW + JUMP_KEEP_W) && mx - mn <= FLAT_W) {
                if (!pend) {
                    pend = true;
                    pendT = rt;
                    pendBase = prevW;
                }
            } else if (!night && mn > solarCap(rt) + SOLAR_MARGIN_W) why = "sol imposible";
            if (pend && why == null) {
                if (prevW - rw >= JUMP_FALL_W || rw < pendBase + JUMP_FALL_W) pend = false; // volvió a caer
                else if (rt - pendT >= CONFIRM_MS) why = "salto";
            }
            if (on == null && why == null && mx < DIS_W) {
                on = Boolean.FALSE; // empieza descargando: sin red (no hay cambio que marcar)
                return;
            }
            if (why != null) {
                long t = pend ? pendT : rt;
                boolean gap = rt - prevT > GAP_MS;
                boolean dusk = night && !isNight(prevT); // se notó justo al anochecer: llegó antes, de día
                if (Boolean.FALSE.equals(on)) ev.add(new Event(t, true, why, prevT, !pend && (gap || dusk)));
                on = Boolean.TRUE;
                pend = false;
            }
        } else {
            String why = null;
            if (mx < DIS_W) why = "descarga";
            else if (mx <= IDLE_W && mn >= DIS_W && prevW >= WAS_IDLE_W) why = "inversor sin red";
            else if (prevW - rw >= DROP_W && step && mx <= prevW - DROP_KEEP_W && prevW > DROP_FROM_W) why = "caída";
            if (why != null) {
                long t = runStart > 0 && rt - runStart <= RUN_MAX_MS ? runStart : rt;
                ev.add(new Event(t, false, why, prevT, rt - prevT > GAP_MS));
                on = Boolean.FALSE;
            }
        }
    }

    /** Lo máximo que puede cargar el sol solo a esa hora (W), según la altura del sol. */
    double solarCap(long t) {
        if (Double.isNaN(lat)) return Double.MAX_VALUE;
        double e = Sun.elevation(lat, lon, t);
        return e <= 0 ? 0 : panelsW * SOLAR_K * Math.sin(Math.toRadians(e)) / Math.sin(Math.toRadians(SOLAR_REF_ELEV));
    }

    private boolean isNight(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        return m >= setMin || m < riseMin;
    }
}
