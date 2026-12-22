package pl.diabetes.calculator.photo;

import pl.diabetes.calculator.helpers.Emoji;

/**
 * How well the models agree. RED means the quality requirement is not met: the meal can still be added, but only after
 * an extra confirmation.
 */
public enum AgreementFlag {
    GREEN(Emoji.GREEN_CIRCLE), YELLOW(Emoji.YELLOW_CIRCLE), RED(Emoji.RED_CIRCLE);

    /** Marks the spread between the models in a reason, e.g. "Δ 20%". */
    public static final String DELTA = "Δ";

    private final Emoji emoji;

    AgreementFlag(Emoji emoji) {
        this.emoji = emoji;
    }

    public String icon() {
        return emoji.getUnicode();
    }

    public AgreementFlag worse(AgreementFlag other) {
        return ordinal() >= other.ordinal() ? this : other;
    }
}
