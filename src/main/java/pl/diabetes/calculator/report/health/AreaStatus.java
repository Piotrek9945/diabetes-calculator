package pl.diabetes.calculator.report.health;

/** Traffic light of one area in the monthly scorecard, set by the area's rules in Java (not by the model). */
public enum AreaStatus {
    GOOD("🟢", "dobrze"),
    ATTENTION("🟡", "do uwagi"),
    CONCERN("🔴", "wymaga działania"),
    NO_DATA("⚪", "brak danych");

    private final String icon;
    private final String label;

    AreaStatus(String icon, String label) {
        this.icon = icon;
        this.label = label;
    }

    public String icon() {
        return icon;
    }

    public String label() {
        return label;
    }

    /** The worse of two statuses; {@link #NO_DATA} counts as the best (it is shown separately). */
    public static AreaStatus worse(AreaStatus a, AreaStatus b) {
        return a.rank() >= b.rank() ? a : b;
    }

    private int rank() {
        return switch (this) {
            case NO_DATA -> 0;
            case GOOD -> 1;
            case ATTENTION -> 2;
            case CONCERN -> 3;
        };
    }
}
