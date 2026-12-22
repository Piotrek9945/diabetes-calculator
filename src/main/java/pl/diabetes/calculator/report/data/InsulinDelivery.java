package pl.diabetes.calculator.report.data;

import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.util.Comparator;
import java.util.List;

/**
 * Insulin on a 5-minute grid: the basal the profile planned (scaled by the active profile switch), the basal actually
 * delivered (AAPS temp basals carry the absolute rate; a newer temp basal ends the previous one), manual boluses and
 * SMB. A slot gets the temp basal that is active at its start.
 */
public class InsulinDelivery {

    public static final long SLOT = 5 * 60_000L;

    private final long start;
    private final double[] scheduled;
    private final double[] delivered;
    private final double[] bolus;
    private final double[] smb;

    public InsulinDelivery(long start, long end, List<Treatment> treatments, ProfileTimeline profiles) {
        this.start = start;
        int slots = (int) Math.max(0, (end - start) / SLOT);
        scheduled = new double[slots];
        delivered = new double[slots];
        bolus = new double[slots];
        smb = new double[slots];
        for (int i = 0; i < slots; i++) {
            scheduled[i] = profiles.hasProfile() ? profiles.at(slotStart(i))
                                                           .basal() * SLOT / 3_600_000.0 : 0;
            delivered[i] = scheduled[i];
        }
        List<Treatment> tempBasals = treatments.stream()
                                               .filter(t -> t.is("Temp Basal") && t.valid() && t.getDate() != null
                                                       && t.getRate() != null)
                                               .sorted(Comparator.comparingLong(Treatment::getDate))
                                               .toList();
        for (int k = 0; k < tempBasals.size(); k++) {
            Treatment tb = tempBasals.get(k);
            long tbEnd = tb.getDate() + tb.durationMillis();
            if (k + 1 < tempBasals.size()) {
                tbEnd = Math.min(tbEnd, tempBasals.get(k + 1)
                                                  .getDate());
            }
            // first slot whose start is at or after the temp basal start
            int first = (int) Math.max(0, Math.floorDiv(tb.getDate() - start + SLOT - 1, SLOT));
            for (int i = first; i < slots && slotStart(i) < tbEnd; i++) {
                delivered[i] = tb.getRate() * SLOT / 3_600_000.0;
            }
        }
        for (Treatment t : treatments) {
            if (!t.valid() || t.getDate() == null || t.getInsulin() == null || t.getInsulin() <= 0) {
                continue;
            }
            int i = slotIndex(t.getDate());
            if (i < 0 || i >= slots) {
                continue;
            }
            if (t.isSmb()) {
                smb[i] += t.getInsulin();
            } else {
                bolus[i] += t.getInsulin();
            }
        }
    }

    public long slotStart(int i) {
        return start + i * SLOT;
    }

    public int slotIndex(long time) {
        return (int) Math.floorDiv(time - start, SLOT);
    }

    public int slots() {
        return scheduled.length;
    }

    /** Sums over the slots with {@code from <= slot start < to}. */
    public Sum sum(long from, long to) {
        Sum sum = new Sum();
        int first = (int) Math.max(0, Math.floorDiv(from - start + SLOT - 1, SLOT));
        for (int i = first; i < slots() && slotStart(i) < to; i++) {
            sum.scheduled += scheduled[i];
            sum.delivered += delivered[i];
            sum.bolus += bolus[i];
            sum.smb += smb[i];
        }
        return sum;
    }

    public static class Sum {
        public double scheduled;
        public double delivered;
        public double bolus;
        public double smb;

        /** Everything given minus the planned basal: what the loop and the boluses added. */
        public double aboveScheduled() {
            return delivered - scheduled + bolus + smb;
        }

        /** Insulin the loop gave on top of the planned basal (temp basal above plan and SMB), without boluses. */
        public double loopExtra() {
            return delivered - scheduled + smb;
        }

        public double total() {
            return delivered + bolus + smb;
        }
    }
}
