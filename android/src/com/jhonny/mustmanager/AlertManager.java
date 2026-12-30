package com.jhonny.mustmanager;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/**
 * Alertas con sonido (canal propio, configurable en los ajustes de Android):
 * SOC bajo, llegó/se fue la corriente, no llegas al amanecer y conexión perdida.
 * Vive en MonitorService, así que funciona con la pantalla apagada.
 */
final class AlertManager {

    private static final String CHANNEL = "alertas";
    private static final int ID_SOC = 100, ID_GRID = 101, ID_SUNRISE = 102, ID_CONN = 103, ID_ALARM = 104, ID_TEST = 199;
    /** Media para la previsión del amanecer: 30 min (abarca un ciclo completo de la nevera, como la pantalla). */
    private static final long SUNRISE_AVG_MS = 30 * 60000L;
    private static final long DIR_MS = 90 * 1000L;   // ventana para saber si ahora carga o descarga
    private static final double IDLE_A = 0.3;        // por debajo, reposo (igual que en la página)
    private static final long ALARM_TEST_MS = 15000L;
    private static final long MIN = 60000L, HOUR = 3600000L;

    /** Solo se avisa de los cambios de la red recientes (no de los que salen al repasar el historial). */
    private static final long GRID_NOTIFY_MS = 30 * MIN;
    private static final long CONN_LOST_MS = 5 * MIN;

    private final Context ctx;
    private final NotificationManager nm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final AlarmPlayer alarm;

    /** Ventana de 30 min de lecturas: {t, corriente A, potencia W}. */
    private final ArrayDeque<double[]> window = new ArrayDeque<double[]>();

    private boolean socWarned, socCriticalWarned;
    /** Llegadas y cortes de la red (los decide GridDetector con las lecturas guardadas). */
    private final GridWatch grid;
    private boolean sunriseAlerted;
    private long sunriseAlertAt, sunriseReachAlerted;
    private boolean connPending, connAlerted;

    AlertManager(Context ctx) {
        this.ctx = ctx;
        this.nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        this.alarm = new AlarmPlayer(ctx);
        this.grid = new GridWatch(ctx);
        grid.startCatchUp(); // lecturas que el detector aún no ha visto (o todo el historial, la primera vez)
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Alertas de la batería", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Batería baja, llegada y corte de la corriente, previsión del amanecer y conexión");
            nm.createNotificationChannel(ch);
        }
    }

    // ------------------------------------------------------------------ entradas

    void onReading(BmsProtocol.Basic b) {
        long now = System.currentTimeMillis();
        Settings s = Settings.load(ctx);
        window.addLast(new double[]{now, b.currentA, b.voltageV * b.currentA});
        while (!window.isEmpty() && now - window.peekFirst()[0] > SUNRISE_AVG_MS) window.removeFirst();

        connectionOk();
        if (s.socAlerts) checkSoc(b, s);
        // La detección va siempre (el apagón de la pantalla y el widget la necesitan); el aviso, si está activado.
        int soc0 = grid.onSoc();
        long since0 = grid.onSince();
        for (GridDetector.Event e : grid.onReading(now)) {
            if (s.gridAlerts && now - e.t < GRID_NOTIFY_MS) notifyGrid(e, b, since0, soc0);
            since0 = grid.onSince();
            soc0 = grid.onSoc();
        }
        if (s.sunriseAlerts) checkSunrise(b, s, now);
        else sunriseAlerted = false;
    }

    /** Media de los últimos 30 min {corriente A, potencia W, ms cubiertos}, o null. La usa también el widget. */
    double[] average30() {
        return average(System.currentTimeMillis(), SUNRISE_AVG_MS);
    }

    /** El BMS no responde o se perdió la conexión (y el usuario no pidió desconectar). */
    void onConnectionProblem() {
        if (connPending || connAlerted || !Settings.load(ctx).connAlerts) return;
        connPending = true;
        h.postDelayed(connLost, CONN_LOST_MS);
    }

    /** El usuario pulsó Desconectar: nada de avisos de conexión ni estados a medias. */
    void onStopped() {
        h.removeCallbacks(connLost);
        connPending = false;
        connAlerted = false;
        nm.cancel(ID_CONN);
        stopAlarm();
        window.clear();
    }

    void test() {
        alert(ID_TEST, "🔔 Prueba de alerta", "Así sonarán las alertas de Must Manager. "
            + "Puedes cambiar el sonido en Ajustes → Notificaciones → Must Manager → Alertas de la batería.");
    }

    /** Prueba de la alarma: suena 15 s con su notificación y su botón Detener. */
    void testAlarm() {
        alarmNotification("⏰ Prueba de alarma", "Así sonará la alarma de batería baja: empieza bajito y sube poco a poco. "
            + "Usa el sonido de alarma de tu reloj de Android.");
        alarm.stop();
        alarm.start(ALARM_TEST_MS);
    }

    /** Botón "Detener alarma" de la notificación, deslizarla, o el usuario pulsó Desconectar. */
    void stopAlarm() {
        alarm.stop();
        nm.cancel(ID_ALARM);
    }

    // ------------------------------------------------------------------ SOC bajo

    private void checkSoc(BmsProtocol.Basic b, Settings s) {
        if (b.soc <= s.socCritical && !socCriticalWarned) {
            socCriticalWarned = true;
            socWarned = true;
            String text = "Nivel crítico: el inversor cortará al " + s.cutoffSoc + " %. Apaga lo que no sea imprescindible.";
            if (s.socAlarm) {
                // Alarma suave en vez del pitido del equipo: notificación con "Detener alarma" y sonido en bucle.
                alarmNotification("🪫 Batería al " + b.soc + " %", text);
                alarm.start(AlarmPlayer.MAX_MS);
            } else {
                alert(ID_SOC, "🪫 Batería al " + b.soc + " %", text);
            }
        } else if (b.soc <= s.socWarn && !socWarned) {
            socWarned = true;
            alert(ID_SOC, "🔋 Batería al " + b.soc + " %", "Ha bajado del " + s.socWarn + " %. Consumo actual: "
                + Math.round(Math.abs(b.voltageV * b.currentA)) + " W.");
        }
        // Se rearman al recuperar 5 puntos, para no repetir el aviso con cada oscilación.
        if (b.soc >= s.socWarn + 5) socWarned = false;
        if (b.soc >= s.socCritical + 5) socCriticalWarned = false;
        // Si la batería se recupera (llegó la red o el sol), la alarma ya no tiene sentido.
        if (b.soc > s.socCritical && b.currentA > 0.3 && alarm.isPlaying()) stopAlarm();
    }

    // ------------------------------------------------------------------ red eléctrica

    private void notifyGrid(GridDetector.Event e, BmsProtocol.Basic b, long onSince, int onSoc) {
        String at = clock.format(new Date(e.t));
        double w = b.voltageV * b.currentA;
        if (e.back) {
            alert(ID_GRID, "⚡ Llegó la corriente", (e.approx ? "Antes de las " : "A las ") + at + " · cargando a "
                + Math.round(Math.max(0, w)) + " W · SOC " + b.soc + " %");
        } else {
            String stay = onSince > 0 && onSince < e.t ? "Estuvo " + duration(e.t - onSince) + " · SOC " + onSoc + " → " + b.soc + " %. " : "";
            alert(ID_GRID, "🔌 Se fue la corriente", "A las " + at + ". " + stay
                + (w < -50 ? "Ahora consumiendo " + Math.round(-w) + " W de la batería." : "Recuerda cambiar el transfer si hace falta."));
        }
    }

    /** El usuario dice en la pantalla que ya volvió la corriente (botón "Ya volvió"). */
    void markGridBack(int soc) {
        grid.markBack(System.currentTimeMillis(), soc);
    }

    // ------------------------------------------------------------------ amanecer

    private void checkSunrise(BmsProtocol.Basic b, Settings s, long now) {
        if (!s.isNight(now)) {
            sunriseAlerted = false;
            return;
        }
        double[] avg = average(now, SUNRISE_AVG_MS);
        if (avg == null || avg[2] < 4 * MIN || avg[0] > -0.3) return; // necesita al menos ~4 min descargando
        double usableAh = b.remainingAh - b.fullAh * s.cutoffSoc / 100.0;
        if (usableAh <= 0) return; // de eso ya avisa el SOC crítico
        long reach = now + (long) (usableAh / -avg[0] * HOUR);
        long sunrise = s.nextSunrise(now);
        if (reach < sunrise) {
            boolean first = !sunriseAlerted;
            boolean worse = reach < sunriseReachAlerted - 30 * MIN && now - sunriseAlertAt >= 30 * MIN;
            if (first || worse) {
                double hoursLeft = (sunrise - now) / (double) HOUR;
                long maxW = Math.round(usableAh * b.voltageV / hoursLeft);
                alert(ID_SUNRISE, "🌙 No llegas al amanecer", "A este ritmo la batería llega al " + s.cutoffSoc + " % a las "
                    + clock.format(new Date(reach)) + ". Para llegar a las " + s.sunrise + ", baja a unos " + maxW
                    + " W de media (ahora " + Math.round(-avg[1]) + " W).");
                sunriseAlerted = true;
                sunriseAlertAt = now;
                sunriseReachAlerted = reach;
            }
        } else if (sunriseAlerted && reach > sunrise + 15 * MIN) {
            sunriseAlerted = false; // ya llega con margen: se rearma por si vuelve a empeorar
        }
    }

    // ------------------------------------------------------------------ conexión

    private final Runnable connLost = new Runnable() {
        @Override
        public void run() {
            connPending = false;
            connAlerted = true;
            alert(ID_CONN, "📡 Sin conexión con el BMS", "Hace más de 5 min que no llegan datos: no se está grabando. "
                + "Acércate a la batería o comprueba que BMS tools está cerrada.");
        }
    };

    private void connectionOk() {
        if (connPending) {
            h.removeCallbacks(connLost);
            connPending = false;
        }
        if (connAlerted) {
            connAlerted = false;
            alert(ID_CONN, "📡 Conexión recuperada", "Vuelven a llegar datos del BMS.");
        }
    }

    // ------------------------------------------------------------------ utilidades

    /** Media en los últimos spanMs: {corriente A, potencia W, ms cubiertos}, o null si no hay datos. */
    /**
     * Media del TRAMO ACTUAL dentro de los últimos spanMs: si ahora descarga, solo desde que dejó de
     * cargar (y al revés). Mezclar la carga con la red (+30 A) con la descarga de después daba
     * "cargando" durante ~20 min tras irse la corriente, o medias absurdas (15 W → 237 h), 26-nov-2026.
     */
    private double[] average(long now, long spanMs) {
        // Dirección actual: media del último minuto y medio.
        double ra = 0;
        int rn = 0;
        Iterator<double[]> it0 = window.descendingIterator();
        while (it0.hasNext()) {
            double[] r = it0.next();
            if (now - r[0] > DIR_MS) break;
            ra += r[1];
            rn++;
        }
        int dir = rn == 0 ? 0 : (ra / rn <= -IDLE_A ? -1 : (ra / rn >= IDLE_A ? 1 : 0));
        double a = 0, w = 0, first = now;
        int n = 0;
        Iterator<double[]> it = window.descendingIterator();
        while (it.hasNext()) {
            double[] r = it.next();
            if (now - r[0] > spanMs) break;
            // Empieza el tramo anterior. Descargando, el reposo también corta: sin red el inversor
            // gasta siempre ≥ 30 W, así que el reposo es de antes del corte (batería llena, 30-dic-2026).
            if ((dir < 0 && r[1] > -IDLE_A) || (dir > 0 && r[1] <= -IDLE_A)) break;
            a += r[1];
            w += r[2];
            first = r[0];
            n++;
        }
        return n == 0 ? null : new double[]{a / n, w / n, now - first};
    }

    private static String duration(long ms) {
        long m = Math.round(ms / (double) MIN);
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }

    /** Notificación de la alarma: botón "Detener alarma" y, al deslizarla, también se detiene. */
    private void alarmNotification(String title, String text) {
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(ctx, CHANNEL) : new Notification.Builder(ctx);
        Intent stop = new Intent(ctx, MonitorService.class).setAction(MonitorService.ACTION_STOP_ALARM);
        PendingIntent stopPi = PendingIntent.getService(ctx, ID_ALARM, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent open = new Intent(ctx, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(ctx, ID_ALARM, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(ID_ALARM, nb.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(openPi)
            .setDeleteIntent(stopPi)
            .addAction(new Notification.Action.Builder(null, "Detener alarma", stopPi).build())
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .build());
    }

    @SuppressWarnings("deprecation")
    private void alert(int id, String title, String text) {
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(ctx, CHANNEL) : new Notification.Builder(ctx);
        if (Build.VERSION.SDK_INT < 26) {
            nb.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        }
        Intent open = new Intent(ctx, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(id, nb.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build());
    }
}
