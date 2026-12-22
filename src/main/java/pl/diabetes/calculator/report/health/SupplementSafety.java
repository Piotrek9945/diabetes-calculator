package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.report.data.FoodPortion;

import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Fixed safety data for supplement advice: tolerable upper intake levels (EFSA), the lab test that checks each
 * nutrient, and interaction and timing rules. The prompt gets them as text ({@link #PROMPT_TEXT}, static so the
 * cached system prompt does not change), and {@link SupplementValidator} checks the AI's doses against them.
 */
public final class SupplementSafety {

    private SupplementSafety() {
    }

    /**
     * One nutrient.
     *
     * @param code             the schema's {@code nutrient} value
     * @param keywords         normalized prefixes that find the nutrient in a supplement's name
     * @param upperLimit       tolerable upper intake level per day in {@code unit}; null when there is none
     * @param supplementalOnly the limit counts supplements only, not food (magnesium)
     * @param labs             catalog types that check the nutrient's status
     * @param blockWithoutLab  never advise it without a recent result of the first lab (iron)
     * @param noSupplement     never advise it as a supplement (potassium: blood pressure drugs)
     */
    public record Nutrient(String code, String label, List<String> keywords, Double upperLimit, String unit,
                           boolean supplementalOnly, List<String> labs, boolean blockWithoutLab,
                           boolean noSupplement, String note, String source) {
    }

    public static final List<Nutrient> NUTRIENT_LIST = List.of(
            new Nutrient("witamina D", "witamina D", List.of("witamina d", "wit d", "d3", "cholekalcyferol",
                                                             "vigantol", "vitamin d"),
                         100.0, "µg", false, List.of("VITAMIN_D"), false, false,
                         "100 µg = 4000 IU; 1 µg = 40 IU",
                         "EFSA 2023; zalecenia polskie 2023 (Płudowski i wsp.)"),
            new Nutrient("żelazo", "żelazo", List.of("zelazo", "zelaz", "ferr", "tardyferon", "iron"),
                         null, "mg", false, List.of("FERRITIN", "HEMOGLOBIN", "MCV"), true, false,
                         "brak UL; tylko po ferrytynie i morfologii", "NIH ODS"),
            new Nutrient("witamina B12", "witamina B12", List.of("b12", "kobalamin", "metylokobalamin",
                                                                 "cyjanokobalamin"),
                         null, "µg", false, List.of("VITAMIN_B12", "MCV"), false, false,
                         "brak UL; nadmiar wydalany", "EFSA"),
            new Nutrient("kwas foliowy", "kwas foliowy", List.of("folian", "foliow", "folic", "metylofolian"),
                         1000.0, "µg", true, List.of("FOLATE", "MCV"), false, false,
                         "UL dotyczy formy syntetycznej (kwas foliowy, metylofolian)", "EFSA"),
            new Nutrient("magnez", "magnez", List.of("magnez", "magne", "mg cytrynian", "magnesium"),
                         250.0, "mg", true, List.of("MAGNESIUM"), false, false,
                         "UL tylko z suplementów; powyżej biegunka", "EFSA"),
            new Nutrient("cynk", "cynk", List.of("cynk", "zinc"),
                         25.0, "mg", false, List.of(), false, false, "nadmiar obniża miedź", "EFSA"),
            new Nutrient("selen", "selen", List.of("selen"),
                         255.0, "µg", false, List.of(), false, false, "", "EFSA 2023"),
            new Nutrient("jod", "jod", List.of("jod", "iod"),
                         600.0, "µg", false, List.of("TSH"), false, false,
                         "przy chorobie tarczycy tylko po konsultacji", "EFSA"),
            new Nutrient("wapń", "wapń", List.of("wapn", "calcium"),
                         2500.0, "mg", false, List.of(), false, false, "łącznie z dietą", "EFSA"),
            new Nutrient("omega-3", "omega-3 (EPA+DHA)", List.of("omega", "epa", "dha", "tran", "olej z ryb"),
                         5.0, "g", false, List.of("OMEGA3_INDEX", "TG"), false, false,
                         "5 g/dzień EPA+DHA bez ryzyka", "EFSA"),
            new Nutrient("witamina B6", "witamina B6", List.of("b6", "pirydoksyn"),
                         12.0, "mg", false, List.of(), false, false, "neuropatia przy nadmiarze", "EFSA 2023"),
            new Nutrient("witamina A", "witamina A (retinol)", List.of("witamina a", "retinol"),
                         3000.0, "µg", false, List.of(), false, false, "beta-karoten się nie liczy", "EFSA"),
            new Nutrient("witamina E", "witamina E", List.of("witamina e", "tokoferol"),
                         300.0, "mg", false, List.of("ALT"), false, false,
                         "przy stłuszczeniu wątroby tylko na zlecenie lekarza", "EFSA"),
            new Nutrient("witamina K", "witamina K", List.of("witamina k", "k2", "menachinon"),
                         null, "µg", false, List.of(), false, false, "interakcja z warfaryną", "EFSA"),
            new Nutrient("potas", "potas", List.of("potas", "kalium", "potassium"),
                         null, "mg", false, List.of("POTASSIUM"), false, true,
                         "nie suplementować bez lekarza (leki na nadciśnienie)", "NIH ODS"),
            new Nutrient("błonnik", "błonnik", List.of("blonnik", "babka plesznik", "psyllium", "inulin"),
                         null, "g", false, List.of(), false, false, "popijać wodą; odstęp od leków", ""),
            new Nutrient("inne", "inne", List.of(), null, "", false, List.of(), false, false, "", ""));

    /** The schema's {@code nutrient} enum. */
    public static final List<String> NUTRIENTS = NUTRIENT_LIST.stream()
                                                              .map(Nutrient::code)
                                                              .toList();

    /** Interaction and timing rules, in Polish. */
    public static final List<String> RULES = List.of(
            "Żelazo: co najmniej 2 h odstępu od wapnia, magnezu, cynku, nabiału, kawy i herbaty; z witaminą C lub "
                    + "posiłkiem z warzywami; najlepiej co drugi dzień (lepsze wchłanianie, mniej skutków ubocznych).",
            "Lewotyroksyna (Euthyrox, Letrox): żelazo, wapń i magnez co najmniej 4 h po niej.",
            "Witaminy D, E, K, A i omega-3 z posiłkiem zawierającym tłuszcz.",
            "Magnez: cytrynian, mleczan lub glicynian zamiast tlenku (lepiej wchłaniany); wieczorem; dawki powyżej "
                    + "250 mg z suplementów dają biegunkę.",
            "Potas: przy ACE-inhibitorach, sartanach lub diuretykach oszczędzających potas suplement grozi "
                    + "hiperkaliemią – tylko z jedzenia (warzywa, strączki), suplement tylko na zlecenie lekarza.",
            "Witamina K i duże dawki omega-3 lub kurkumy: ostrożnie przy lekach przeciwkrzepliwych.",
            "Stłuszczenie wątroby: bez preparatów ziołowych \"na wątrobę\", ekstraktu z zielonej herbaty, dużych "
                    + "dawek witaminy A; witamina E tylko na zlecenie hepatologa.",
            "Witamina D w Polsce: dorośli 800–2000 IU/dzień od września do kwietnia, cały rok przy małej ekspozycji "
                    + "na słońce; dawkę dobiera się do wyniku 25(OH)D (cel 30–50 ng/ml).",
            "Wybór produktu: lek OTC z Rejestru Produktów Leczniczych ma kontrolowaną dawkę; suplement diety jest "
                    + "tylko zgłoszony do GIS – szukaj niezależnych badań jakości.",
            "Nie dubluj składników: policz dawkę z multiwitaminy i wszystkich suplementów razem.");

    public static final String PROMPT_TEXT = promptText();

    private static String promptText() {
        StringBuilder b = new StringBuilder("Górne bezpieczne poziomy spożycia (UL, dziennie, dorośli) i badanie "
                                                    + "kontrolne:\n");
        for (Nutrient n : NUTRIENT_LIST) {
            if (n.code()
                 .equals("inne")) {
                continue;
            }
            b.append("- ")
             .append(n.label())
             .append(": ");
            if (n.upperLimit() != null) {
                b.append("UL ")
                 .append(fmt(n.upperLimit()))
                 .append(' ')
                 .append(n.unit());
                if (n.supplementalOnly()) {
                    b.append(" (tylko z suplementów)");
                }
            } else {
                b.append("brak UL");
            }
            if (!n.labs()
                  .isEmpty()) {
                b.append("; badanie: ")
                 .append(String.join(", ", n.labs()));
            }
            if (!n.note()
                  .isEmpty()) {
                b.append("; ")
                 .append(n.note());
            }
            b.append('\n');
        }
        b.append("Zasady interakcji i pory przyjmowania:\n");
        RULES.forEach(r -> b.append("- ")
                            .append(r)
                            .append('\n'));
        return b.toString();
    }

    /** The nutrient by schema code. */
    public static Optional<Nutrient> byCode(String code) {
        if (code == null) {
            return Optional.empty();
        }
        return NUTRIENT_LIST.stream()
                            .filter(n -> n.code()
                                          .equalsIgnoreCase(code.trim()))
                            .findFirst();
    }

    /** The nutrient a supplement's name points to, e.g. "Vigantoletten D3 1000" → vitamin D; empty when unknown. */
    public static Optional<Nutrient> forName(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        String text = " " + normalize(name) + " ";
        for (Nutrient n : NUTRIENT_LIST) {
            for (String k : n.keywords()) {
                if (text.contains(" " + k)) {
                    return Optional.of(n);
                }
            }
        }
        return Optional.empty();
    }

    /** All nutrients a name points to (a multivitamin can match several); empty when unknown. */
    public static List<Nutrient> allForName(String name) {
        List<Nutrient> result = new ArrayList<>();
        if (name == null || name.isBlank()) {
            return result;
        }
        String text = " " + normalize(name) + " ";
        for (Nutrient n : NUTRIENT_LIST) {
            if (n.keywords()
                 .stream()
                 .anyMatch(k -> text.contains(" " + k))) {
                result.add(n);
            }
        }
        return result;
    }

    /**
     * {@code amount} in {@code unit} converted to the nutrient's unit (IU → µg for vitamin D, mg ↔ µg ↔ g); null when
     * it cannot be converted (e.g. "kaps.").
     */
    public static Double toNutrientUnit(Nutrient n, Double amount, String unit) {
        if (amount == null || unit == null) {
            return null;
        }
        String u = unit.trim()
                       .toLowerCase(Locale.ROOT)
                       .replace("mcg", "µg")
                       .replace("ug", "µg")
                       .replace("j.m.", "iu")
                       .replace("jm", "iu");
        String target = n.unit();
        if (u.equals("iu")) {
            return n.code()
                    .equals("witamina D") ? convert(amount / 40.0, "µg", target) : null;
        }
        return convert(amount, u, target);
    }

    private static Double convert(double amount, String from, String to) {
        double mg = switch (from) {
            case "µg" -> amount / 1000.0;
            case "mg" -> amount;
            case "g" -> amount * 1000.0;
            default -> Double.NaN;
        };
        if (Double.isNaN(mg)) {
            return null;
        }
        return switch (to) {
            case "µg" -> mg * 1000.0;
            case "mg" -> mg;
            case "g" -> mg / 1000.0;
            default -> null;
        };
    }

    /** September to April: little sun for vitamin D in Poland. */
    public static boolean lowSunSeason(LocalDate date) {
        Month m = date.getMonth();
        return m.getValue() >= Month.SEPTEMBER.getValue() || m.getValue() <= Month.APRIL.getValue();
    }

    public static String normalize(String s) {
        return FoodPortion.key(s)
                       .replaceAll("[^a-z0-9 ]", " ")
                       .replaceAll("\\s+", " ")
                       .trim();
    }

    public static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
