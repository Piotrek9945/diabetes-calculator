package pl.diabetes.calculator.model.entity;

import lombok.Getter;

import java.util.ArrayList;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Catalog of lab results and check-ups entered by the user ({@code POST /health-record}). {@link #defaultUnit} is used
 * when the request has no unit; for exams (eye, foot) the value is optional and only the date matters.
 * <p>
 * The weekly report picks from this catalog which checks the web form offers ({@code checksToRecord}, see
 * {@code HealthRecordTypeService}); see {@link Tier} for what is shown before a report has picked any.
 */
@Getter
public enum HealthRecordType {
    HBA1C("%", "HbA1c", 6, 3.0, 20.0, Tier.CORE,
            "zalecane co 3 miesiące, minimalnie co 6",
            "Średnia glikemia z ok. 3 miesięcy. Główny wskaźnik wyrównania cukrzycy i ryzyka powikłań; sprawdza, czy GMI z CGM pasuje do rzeczywistości."),
    BP_SYS("mmHg", "ciśnienie skurczowe", 12, 60.0, 260.0, Tier.CORE,
            "zalecane 2× w tygodniu, rano i wieczorem, minimalnie raz w tygodniu",
            "Ciśnienie tętnicze. Przy cukrzycy i nadciśnieniu cel to poniżej 130/80; wysokie ciśnienie przyspiesza powikłania w sercu, nerkach i oczach."),
    BP_DIA("mmHg", "ciśnienie rozkurczowe", 12, 30.0, 160.0, Tier.CORE,
            "zalecane 2× w tygodniu, rano i wieczorem, minimalnie raz w tygodniu",
            "Ciśnienie tętnicze. Przy cukrzycy i nadciśnieniu cel to poniżej 130/80; wysokie ciśnienie przyspiesza powikłania w sercu, nerkach i oczach."),
    LDL("mg/dl", "cholesterol LDL", 12, 10.0, 500.0, Tier.CORE,
            "raz w roku",
            "Cholesterol „zły”. Główny cel w zapobieganiu miażdżycy; przy cukrzycy docelowe wartości są niższe niż u osób zdrowych."),
    HDL("mg/dl", "cholesterol HDL", 12, 5.0, 200.0, Tier.STANDARD,
            "raz w roku",
            "Cholesterol „dobry”. Niski zwiększa ryzyko chorób serca; razem z LDL i trójglicerydami tworzy lipidogram."),
    TG("mg/dl", "trójglicerydy", 12, 10.0, 3000.0, Tier.STANDARD,
            "raz w roku",
            "Trójglicerydy. Rosną przy gorszym wyrównaniu, nadmiarze cukrów prostych, alkoholu i stłuszczeniu wątroby."),
    TOTAL_CHOL("mg/dl", "cholesterol całkowity", 12, 50.0, 800.0, Tier.EXTRA,
            "raz w roku",
            "Cholesterol całkowity. Część lipidogramu, mniej ważny niż LDL."),
    EGFR("ml/min/1,73m²", "eGFR", 12, 1.0, 200.0, Tier.CORE,
            "raz w roku",
            "Szacowana wydolność nerek, liczona z kreatyniny. Wykrywa przewlekłą chorobę nerek, jedno z powikłań cukrzycy."),
    UACR("mg/g", "albuminuria (UACR)", 12, 0.0, 5000.0, Tier.CORE,
            "raz w roku",
            "Albumina w moczu (stosunek do kreatyniny). Najwcześniejszy znak cukrzycowego uszkodzenia nerek, zanim spadnie eGFR."),
    CREATININE("mg/dl", "kreatynina", 12, 0.1, 20.0, Tier.EXTRA,
            "raz w roku",
            "Kreatynina we krwi; na jej podstawie liczy się eGFR."),
    WEIGHT("kg", "masa ciała", 12, 20.0, 300.0, Tier.CORE,
            "zalecane raz w tygodniu, rano na czczo, minimalnie raz w miesiącu",
            "Masa ciała. Jej zmiany wpływają na zapotrzebowanie na insulinę, ciśnienie i stłuszczenie wątroby."),
    WAIST("cm", "obwód talii", 12, 40.0, 200.0, Tier.EXTRA,
            "zalecane co 3 miesiące, minimalnie raz w roku",
            "Obwód talii. Miara tłuszczu brzusznego; lepiej niż BMI pokazuje ryzyko metaboliczne i stłuszczenia wątroby."),
    TSH("mIU/l", "TSH", 12, 0.001, 100.0, Tier.STANDARD,
            "raz w roku",
            "Hormon sterujący tarczycą. Choroby tarczycy (np. Hashimoto) częściej towarzyszą cukrzycy typu 1 i zmieniają zapotrzebowanie na insulinę."),
    FT4("ng/dl", "FT4", 12, 0.1, 10.0, Tier.EXTRA,
            "raz w roku",
            "Wolny hormon tarczycy. Uzupełnia TSH, gdy jest nieprawidłowe."),
    ALT("U/l", "ALT", 12, 1.0, 2000.0, Tier.EXTRA,
            "raz w roku",
            "Enzym wątrobowy. Przy stłuszczeniu wątroby pokazuje, czy jest w niej stan zapalny."),
    AST("U/l", "AST", 12, 1.0, 2000.0, Tier.EXTRA,
            "raz w roku",
            "Enzym wątrobowy. Razem z ALT i płytkami krwi służy do oceny ryzyka włóknienia wątroby (wskaźnik FIB-4)."),
    GGT("U/l", "GGTP", 12, 1.0, 3000.0, Tier.EXTRA,
            "raz w roku",
            "Enzym wątrobowy. Rośnie przy stłuszczeniu wątroby i po alkoholu."),
    VITAMIN_D("ng/ml", "witamina D (25-OH)", 12, 1.0, 200.0, Tier.EXTRA,
            "raz w roku, najlepiej jesienią",
            "Witamina D. Niedobór jest w Polsce częsty, zwłaszcza zimą; ważna dla kości i odporności."),
    ANTI_TTG("U/ml", "przeciwciała przeciw transglutaminazie (celiakia)", 24, 0.0, 1000.0, Tier.EXTRA,
            "co 2 lata lub przy objawach",
            "Przeciwciała w kierunku celiakii. Celiakia częściej współistnieje z cukrzycą typu 1 i może dawać niewyjaśnione hipoglikemie."),
    ANTI_TPO("IU/ml", "przeciwciała anty-TPO (tarczyca)", 36, 0.0, 5000.0, Tier.EXTRA,
            "co 2–5 lat lub przy nieprawidłowym TSH",
            "Przeciwciała przeciw peroksydazie tarczycowej. Wykrywają autoimmunologiczne zapalenie tarczycy (Hashimoto), częstsze przy cukrzycy typu 1."),
    FERRITIN("ng/ml", "ferrytyna", 12, 1.0, 2000.0, Tier.EXTRA,
            "raz w roku; przy suplementacji żelaza kontrola po ok. 3 miesiącach",
            "Zapas żelaza w organizmie. Bez jej wyniku nie zaleca się żelaza; niska bywa przy celiakii. 1 µg/l = 1 ng/ml."),
    HEMOGLOBIN("g/dl", "hemoglobina (morfologia)", 12, 3.0, 25.0, Tier.EXTRA,
            "raz w roku",
            "Hemoglobina z morfologii krwi. Niska oznacza niedokrwistość (np. z niedoboru żelaza lub B12)."),
    MCV("fl", "MCV (morfologia)", 12, 50.0, 150.0, Tier.EXTRA,
            "raz w roku",
            "Średnia objętość krwinki czerwonej. Małe krwinki sugerują brak żelaza, duże – brak B12 lub kwasu foliowego."),
    PLATELETS("tys./µl", "płytki krwi (morfologia)", 12, 5.0, 1500.0, Tier.EXTRA,
            "raz w roku",
            "Płytki krwi. Razem z ALT i AST służą do wskaźnika FIB-4 (ryzyko włóknienia wątroby)."),
    VITAMIN_B12("pg/ml", "witamina B12", 12, 50.0, 3000.0, Tier.EXTRA,
            "raz w roku przy ryzyku niedoboru",
            "Witamina B12. Autoimmunologiczne zapalenie żołądka częściej towarzyszy cukrzycy typu 1; niedobór daje anemię i neuropatię."),
    FOLATE("ng/ml", "kwas foliowy", 12, 0.5, 50.0, Tier.EXTRA,
            "przy nieprawidłowym MCV lub niskim spożyciu warzyw",
            "Foliany. Niedobór przy małej ilości warzyw liściastych i strączków; razem z B12 wyjaśnia duże krwinki."),
    MAGNESIUM("mg/dl", "magnez", 12, 0.5, 7.0, Tier.EXTRA,
            "przy objawach lub przed suplementacją",
            "Magnez w surowicy. Niski bywa rzadko, ale łatwo go sprawdzić przed suplementacją."),
    POTASSIUM("mmol/l", "potas", 12, 2.0, 8.0, Tier.EXTRA,
            "raz w roku przy lekach na nadciśnienie",
            "Potas w surowicy. Leki na nadciśnienie (np. ACE-inhibitory, sartany) mogą go podnosić; ważny przed zmianą diety lub suplementów."),
    OMEGA3_INDEX("%", "indeks omega-3", 12, 1.0, 20.0, Tier.EXTRA,
            "badanie prywatne, nie rutynowe; kontrola ok. 3 miesiące po zmianie diety lub suplementacji",
            "Udział EPA+DHA w krwinkach. Pokazuje, ile omega-3 dostarczają ryby lub kapsułki; cel ok. 8%."),
    EYE_EXAM("", "badanie dna oka", 12, null, null, Tier.CORE,
            "raz w roku",
            "Badanie dna oka u okulisty. Wykrywa retinopatię cukrzycową, zanim pogorszy się wzrok."),
    FOOT_EXAM("", "badanie stóp", 12, null, null, Tier.CORE,
            "raz w roku u lekarza",
            "Badanie stóp u lekarza (czucie, tętno, skóra). Wykrywa neuropatię i ryzyko stopy cukrzycowej."),
    /**
     * A test outside the catalog, named by the user ({@code HealthRecord.name}), with a number or a text result. Not
     * part of the catalog, the form's offered checks or lab-visit planning; only shown to the AI.
     */
    CUSTOM("", "inne badanie", 12, null, null, Tier.EXTRA,
            "",
            "Badanie spoza katalogu, wpisane przez użytkownika.");

    /** Code of blood pressure in the report's {@code checksToRecord} and in the web form: one entry for both values. */
    public static final String BP = "BP";

    private final String defaultUnit;
    private final String label;
    /** How often it should be checked (ADA Standards of Care 2026 / PTD 2026), in months. */
    private final int intervalMonths;
    /** Accepted value range in {@link #defaultUnit}; null for exams without a value. */
    private final Double min;
    private final Double max;
    private final Tier tier;
    /**
     * Recommended and minimum frequency in Polish, shown in the web "Katalog badań" table. Home measurements
     * (blood pressure, weight, waist) follow ESC 2024 / PTD 2026; labs and exams match {@link #intervalMonths}.
     */
    private final String frequency;
    /** What the check is and why it matters, in Polish (the web "Katalog badań" table). */
    private final String description;

    HealthRecordType(String defaultUnit, String label, int intervalMonths, Double min, Double max, Tier tier,
                     String frequency, String description) {
        this.defaultUnit = defaultUnit;
        this.label = label;
        this.intervalMonths = intervalMonths;
        this.min = min;
        this.max = max;
        this.tier = tier;
        this.frequency = frequency;
        this.description = description;
    }

    /** Which checks are offered before a report picks them, and which are reminded when never entered. */
    public enum Tier {
        /** Standard diabetes set: shown by default, reminded when never entered. */
        CORE,
        /** Shown by default, not reminded when never entered. */
        STANDARD,
        /** Only shown when a report asks for it. */
        EXTRA
    }

    /** Where the check is done: lab tests are bundled into one lab visit at most every 6 months. */
    public enum Kind {
        /** Blood or urine test in a laboratory. */
        LAB,
        /** Measured at home (watch, blood pressure monitor, scale, tape). */
        HOME,
        /** Exam by a doctor (eye, foot). */
        EXAM,
        /** A custom test outside the catalog ({@link #CUSTOM}). */
        OTHER
    }

    /** Shortest interval between two lab visits, in months: lab tests are recommended as one package per visit. */
    public static final int MIN_LAB_INTERVAL_MONTHS = 6;

    /** Exhaustive on purpose: a new type does not compile until its kind is chosen. */
    public Kind getKind() {
        return switch (this) {
            case HBA1C, LDL, HDL, TG, TOTAL_CHOL, EGFR, UACR, CREATININE, TSH, FT4, ALT, AST, GGT, VITAMIN_D,
                 ANTI_TTG, ANTI_TPO, FERRITIN, HEMOGLOBIN, MCV, PLATELETS, VITAMIN_B12, FOLATE, MAGNESIUM,
                 POTASSIUM, OMEGA3_INDEX -> Kind.LAB;
            case BP_SYS, BP_DIA, WEIGHT, WAIST -> Kind.HOME;
            case EYE_EXAM, FOOT_EXAM -> Kind.EXAM;
            case CUSTOM -> Kind.OTHER;
        };
    }

    /** False only for {@link #CUSTOM}. */
    public boolean isCatalog() {
        return this != CUSTOM;
    }

    /** Other names a lab prints for a catalog test, normalized (see {@link #normalize}). */
    private static final Map<String, HealthRecordType> ALIASES = Map.of(
            "hgb", HEMOGLOBIN, "hb", HEMOGLOBIN, "plt", PLATELETS, "ggt", GGT, "witaminad", VITAMIN_D,
            "witaminab12", VITAMIN_B12, "cholesterolhdl", HDL, "cholesterolldl", LDL);

    private static String normalize(String s) {
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                         .replace('ł', 'l')
                         .replaceAll("[^a-z0-9]", "");
    }

    /**
     * The catalog type a user-named test really is ("MCV", "hemoglobina", "HGB"), so a result typed as
     * {@link #CUSTOM} is not hidden from the report. Matches the code, the label without its parenthesis and a few
     * aliases. Blood pressure is not matched: it needs two values.
     */
    public static Optional<HealthRecordType> fromCustomName(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        String key = normalize(name);
        if (ALIASES.containsKey(key)) {
            return Optional.of(ALIASES.get(key));
        }
        for (HealthRecordType t : catalog()) {
            if (t == BP_SYS || t == BP_DIA) {
                continue;
            }
            String label = t.label.replaceAll("\\s*\\(.*?\\)", "");
            if (key.equals(normalize(t.name())) || key.equals(normalize(label)) || key.equals(normalize(t.label))) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }

    /** The catalog: every type except {@link #CUSTOM}. */
    public static List<HealthRecordType> catalog() {
        List<HealthRecordType> types = new ArrayList<>();
        for (HealthRecordType t : values()) {
            if (t.isCatalog()) {
                types.add(t);
            }
        }
        return types;
    }

    /**
     * Blood pressure: stays recommended in the web form after a result is entered, while other checks leave the
     * recommended group once done.
     */
    public boolean isFrequent() {
        return this == BP_SYS || this == BP_DIA;
    }

    /**
     * When the next result is due after one dated {@code last}: a week for weight, else {@link #intervalMonths}
     * (at least {@link #MIN_LAB_INTERVAL_MONTHS} for a lab test).
     */
    public LocalDate nextDue(LocalDate last) {
        if (this == WEIGHT) {
            return last.plusDays(7);
        }
        return last.plusMonths(isLab() ? Math.max(intervalMonths, MIN_LAB_INTERVAL_MONTHS) : intervalMonths);
    }

    public boolean isLab() {
        return getKind() == Kind.LAB;
    }

    /** Reminded by the report when never entered. */
    public boolean isCore() {
        return tier == Tier.CORE;
    }

    /** Offered by the web form when no report has picked checks yet. */
    public boolean isListedByDefault() {
        return tier != Tier.EXTRA;
    }

    /** False for exams (eye, foot) where only the date matters, and for {@link #CUSTOM}. */
    public boolean isValueRequired() {
        return min != null;
    }

    /** The report/form code: {@link #BP} for both blood pressure values, else the name. */
    public String code() {
        return this == BP_SYS || this == BP_DIA ? BP : name();
    }

    /** Distinct report/form codes in catalog order ({@code BP} once). */
    public static List<String> codes() {
        List<String> codes = new ArrayList<>();
        for (HealthRecordType t : catalog()) {
            if (!codes.contains(t.code())) {
                codes.add(t.code());
            }
        }
        return codes;
    }

    /** Codes the form offers before any report has picked checks ({@link #isListedByDefault()}). */
    public static List<String> defaultCodes() {
        List<String> codes = new ArrayList<>();
        for (HealthRecordType t : catalog()) {
            if (t.isListedByDefault() && !codes.contains(t.code())) {
                codes.add(t.code());
            }
        }
        return codes;
    }

    /** "HBA1C – HbA1c, BP – ciśnienie tętnicze, ..." for the report prompt. */
    public static String catalogDescription() {
        List<String> parts = new ArrayList<>();
        for (HealthRecordType t : catalog()) {
            if (t == BP_DIA) {
                continue;
            }
            parts.add(t == BP_SYS ? BP + " – ciśnienie tętnicze" : t.name() + " – " + t.getLabel());
        }
        return String.join(", ", parts);
    }
}
