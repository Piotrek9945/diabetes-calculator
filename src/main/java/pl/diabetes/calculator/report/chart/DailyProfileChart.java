package pl.diabetes.calculator.report.chart;

import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator.HourStats;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.function.Function;

/**
 * AGP-style daily profile drawn with plain Java2D (no chart library): median line, 25-75% and 5-95% bands per hour,
 * target range 70-180 shaded, lines at 54, 70, 180 and 250. Hour values are plotted at the middle of each hour and the
 * curve wraps around midnight.
 */
public final class DailyProfileChart {

    static final int WIDTH = 1000;
    static final int HEIGHT = 450;
    private static final int LEFT = 55;
    private static final int RIGHT = 20;
    private static final int TOP = 40;
    private static final int BOTTOM = 40;
    private static final int MAX_BG = 350;
    private static final int MIN_BG = 40;

    static {
        System.setProperty("java.awt.headless", "true"); // Tomcat on a server without a display
    }

    private DailyProfileChart() {
    }

    public static byte[] render(List<HourStats> hours, String title) {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, WIDTH, HEIGHT);

            g.setColor(new Color(0xE8F5E9));
            g.fillRect(LEFT, y(180), plotWidth(), y(70) - y(180));

            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            for (int bg : new int[]{54, 70, 180, 250}) {
                g.setColor(bg == 70 || bg == 180 ? new Color(0x2E7D32) : new Color(0xC62828));
                g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{6, 4},
                                            0));
                g.drawLine(LEFT, y(bg), WIDTH - RIGHT, y(bg));
                g.drawString(String.valueOf(bg), 18, y(bg) + 4);
            }
            g.setStroke(new BasicStroke(1));
            g.setColor(new Color(0x9E9E9E));
            for (int h = 0; h <= 24; h += 3) {
                int x = x(h);
                g.drawLine(x, HEIGHT - BOTTOM, x, HEIGHT - BOTTOM + 5);
                g.drawString("%02d:00".formatted(h % 24), x - 16, HEIGHT - BOTTOM + 20);
            }
            g.drawRect(LEFT, TOP, plotWidth(), HEIGHT - TOP - BOTTOM);

            boolean any = hours.stream()
                               .anyMatch(h -> h.p50() != null);
            if (any) {
                band(g, hours, HourStats::p5, HourStats::p95, new Color(0x90CAF9));
                band(g, hours, HourStats::p25, HourStats::p75, new Color(0x42A5F5));
                line(g, hours, HourStats::p50, new Color(0x0D47A1), 3);
            } else {
                g.setColor(Color.GRAY);
                g.drawString("Brak danych CGM", WIDTH / 2 - 50, HEIGHT / 2);
            }

            g.setColor(Color.BLACK);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
            g.drawString(title, LEFT, 25);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.setColor(new Color(0x0D47A1));
            g.drawString("mediana", WIDTH - 330, 25);
            g.setColor(new Color(0x42A5F5));
            g.drawString("25-75%", WIDTH - 250, 25);
            g.setColor(new Color(0x64B5F6));
            g.drawString("5-95%", WIDTH - 185, 25);
            g.setColor(new Color(0x2E7D32));
            g.drawString("zakres 70-180", WIDTH - 125, 25);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static int plotWidth() {
        return WIDTH - LEFT - RIGHT;
    }

    private static int x(double hour) {
        return LEFT + (int) Math.round(hour / 24 * plotWidth());
    }

    private static int y(double bg) {
        double clamped = Math.max(MIN_BG, Math.min(MAX_BG, bg));
        return TOP + (int) Math.round((MAX_BG - clamped) / (MAX_BG - MIN_BG) * (HEIGHT - TOP - BOTTOM));
    }

    /** Points at hour+0.5, plus wrapped points at both ends so the curve spans 0-24. */
    private static double[][] points(List<HourStats> hours, Function<HourStats, Double> value) {
        double[][] p = new double[26][];
        for (int i = -1; i <= 24; i++) {
            HourStats h = hours.get(Math.floorMod(i, 24));
            Double v = value.apply(h);
            p[i + 1] = v == null ? null : new double[]{i + 0.5, v};
        }
        return p;
    }

    private static void band(Graphics2D g, List<HourStats> hours, Function<HourStats, Double> low,
                             Function<HourStats, Double> high, Color color) {
        double[][] lo = points(hours, low);
        double[][] hi = points(hours, high);
        Polygon polygon = new Polygon();
        for (double[] p : hi) {
            if (p != null) {
                polygon.addPoint(clipX(p[0]), y(p[1]));
            }
        }
        for (int i = lo.length - 1; i >= 0; i--) {
            if (lo[i] != null) {
                polygon.addPoint(clipX(lo[i][0]), y(lo[i][1]));
            }
        }
        g.setColor(color);
        g.setClip(LEFT, TOP, plotWidth(), HEIGHT - TOP - BOTTOM);
        g.fillPolygon(polygon);
        g.setClip(null);
    }

    private static void line(Graphics2D g, List<HourStats> hours, Function<HourStats, Double> value, Color color,
                             float width) {
        Path2D path = new Path2D.Double();
        boolean started = false;
        for (double[] p : points(hours, value)) {
            if (p == null) {
                started = false;
                continue;
            }
            if (started) {
                path.lineTo(clipX(p[0]), y(p[1]));
            } else {
                path.moveTo(clipX(p[0]), y(p[1]));
                started = true;
            }
        }
        g.setClip(LEFT, TOP, plotWidth(), HEIGHT - TOP - BOTTOM);
        g.setColor(color);
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(path);
        g.setClip(null);
        g.setStroke(new BasicStroke(1));
    }

    private static int clipX(double hour) {
        return x(hour);
    }
}
