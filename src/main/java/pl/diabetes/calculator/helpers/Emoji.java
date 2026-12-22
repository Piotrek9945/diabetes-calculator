package pl.diabetes.calculator.helpers;

public enum Emoji {
    NOTEPAD("\uD83D\uDDD2"), FORK_AND_KNIFE_WITH_PLATE("🍽️"), SYRINGE("\uD83D\uDC89"), WHEAT("\uD83C\uDF3E"), MEAT(
            "\uD83E\uDD69"), CLOCK("\uD83D\uDD56"), TICK("✅"), EQUALITY_SIGN("\uD83D\uDFF0"), UNDO("↺"), ERROR("❌"), QUESTION_MARK(
            "❓"), EXTENDED_BOLUS("〰"), GREEN_CIRCLE("🟢"), YELLOW_CIRCLE("🟡"), RED_CIRCLE(
            "🔴"), WARNING("⚠️"), FIRE("🔥"), BUTTER("🧈"), EGG("🥚"), ROBOT(
            "🤖"), REPEAT("🔁"), MONEY("💰"), ALARM_CLOCK("⏰"), CHART_INCREASING("📈");

    private final String name;

    Emoji(String name) {
        this.name = name;
    }

    public String getUnicode() {
        return name;
    }
}
