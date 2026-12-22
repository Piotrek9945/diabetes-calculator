package pl.diabetes.calculator.bolus;

import pl.diabetes.calculator.report.data.InsulinConfig;

/**
 * The oref exponential insulin curve AAPS uses ({@code InsulinOrefBasePlugin}): the part of a unit still on board some
 * minutes after delivery. The meal balance puts carbs on the same curve, so a meal bolused with its dose nets to ~0.
 *
 * @param peakMinutes activity peak, from the AAPS insulin (Profile Switch {@code icfg})
 * @param diaMinutes  end of action, from the same
 */
public record InsulinCurve(double peakMinutes, double diaMinutes) {

    /** The insulin of the Profile Switch in effect; null without its peak and DIA (no guessed insulin). */
    public static InsulinCurve of(InsulinConfig insulin) {
        if (insulin == null || insulin.diaHours() == null || insulin.peakMinutes() == null) {
            return null;
        }
        return new InsulinCurve(insulin.peakMinutes(), insulin.diaHours() * 60);
    }

    /** 1 at delivery (and before), 0 from the DIA on. */
    public double remaining(double minutes) {
        if (minutes <= 0) {
            return 1;
        }
        if (minutes >= diaMinutes) {
            return 0;
        }
        double td = diaMinutes;
        double tp = peakMinutes;
        double tau = tp * (1 - tp / td) / (1 - 2 * tp / td);
        double a = 2 * tau / td;
        double s = 1 / (1 - a + (1 + a) * Math.exp(-td / tau));
        double t = minutes;
        return 1 - s * (1 - a) * ((t * t / (tau * td * (1 - a)) - t / tau - 1) * Math.exp(-t / tau) + 1);
    }

    public long diaMillis() {
        return Math.round(diaMinutes * 60_000);
    }
}
