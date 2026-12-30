import com.jhonny.mustmanager.GridDetector;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/**
 * Prueba del detector de la red con casos sacados de lecturas reales de diciembre de 2026 (una cada 10 s).
 * Se ejecuta con tools/test-grid.ps1 y en GitHub Actions.
 */
public class GridDetectorTest {
    static int fails = 0;
    static final long S = 10000L;

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-4")); // hora de Cuba (UTC−4), como el dispositivo
        // 1. Noche, batería llena con red (0 W); se va: −30 W (inversor sin red) y 50 s después el transfer (−1000 W).
        {
            Run r = new Run(true, at(19, 10));
            r.add(20, 0).add(4, -31).add(30, -1000);
            r.expect("corte de noche marcado en el primer −30 W", false, at(19, 10) + 20 * S);
        }
        // 2. Mediodía: la red entra de golpe (de 50 a 980 W en una lectura) y se queda plana: llegada a la hora del salto.
        {
            Run r = new Run(false, at(13, 50));
            r.add(30, 50).add(1, 690).addRamp(150, 690, 960);
            r.expect("llegada de día por salto (7-dic 13:56)", true, at(13, 50) + 30 * S);
        }
        // 3. Mediodía con sol: se apaga un aparato de ~500 W (450 → 1000 W) y 10 min después vuelve: no es la red.
        {
            Run r = new Run(false, at(12, 30));
            r.add(30, 450).add(60, 1000).add(60, 450).add(60, 1000);
            r.expectNone("aparato que se enciende y se apaga con el sol");
        }
        // 4. 9 de la mañana: −166 → 1108 W. El sol no puede dar tanto a esa hora: llegada al momento.
        {
            Run r = new Run(false, at(9, 5));
            r.add(25, -166).add(60, 1100);
            r.expect("llegada por la mañana: el sol no puede dar tanto (11-dic 09:09)", true, at(9, 5) + 25 * S);
        }
        // 5. Noche: la red carga a ~900 W.
        {
            Run r = new Run(false, at(21, 20));
            r.add(20, -300).add(30, 900);
            r.expect("llegada de noche", true, at(21, 20) + 20 * S);
        }
        // 6. Sol saliendo de una nube en rampa (no es un escalón de una lectura): nada.
        {
            Run r = new Run(false, at(13, 2));
            r.add(10, 430).add(1, 480).add(1, 594).add(1, 555).add(1, 715).addRamp(60, 1000, 970);
            r.expectNone("el sol sale de una nube (rampa, 18-dic 13:03)");
        }
        // 7. Con la red cargando, la batería vuelve a descargar: corte.
        {
            Run r = new Run(true, at(17, 30));
            r.add(30, 419).add(30, -1300);
            r.expect("corte con la red cargando (7-dic 17:40)", false, at(17, 30) + 30 * S);
        }
        System.out.println(fails == 0 ? "OK: todas las pruebas del detector de la red pasan" : fails + " pruebas fallan");
        System.exit(fails == 0 ? 0 : 1);
    }

    static long at(int h, int m) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2026, Calendar.DECEMBER, 11, h, m, 0);
        return c.getTimeInMillis();
    }

    static final class Run {
        final GridDetector d;
        long t;
        double lastW;
        final List<GridDetector.Event> ev = new ArrayList<GridDetector.Event>();

        Run(boolean on, long t0) {
            d = new GridDetector(1020, 23.133, -82.383, 7 * 60 + 50, 18 * 60 + 43, on);
            t = t0;
        }

        Run add(int n, double w) {
            for (int i = 0; i < n; i++) {
                ev.addAll(d.feed(t, w));
                t += S;
            }
            lastW = w;
            return this;
        }

        Run addRamp(int n, double from, double to) {
            for (int i = 0; i < n; i++) {
                ev.addAll(d.feed(t, from + (to - from) * i / Math.max(1, n - 1)));
                t += S;
            }
            lastW = to;
            return this;
        }

        void expect(String name, boolean back, long when) {
            add(12, lastW); // igual que la última: solo para que se decidan las últimas lecturas
            boolean ok = ev.size() == 1 && ev.get(0).back == back && ev.get(0).t == when;
            report(name, ok);
        }

        void expectNone(String name) {
            report(name, ev.isEmpty());
        }

        void report(String name, boolean ok) {
            if (!ok) fails++;
            StringBuilder sb = new StringBuilder(ok ? "  ✔ " : "  ✘ ").append(name);
            if (!ok) for (GridDetector.Event e : ev) sb.append(" [").append(e.back ? "llega " : "se va ").append((e.t - ev.get(0).t)).append(" ").append(e.why).append("]");
            System.out.println(sb);
        }
    }
}
