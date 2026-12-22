package pl.diabetes.calculator.report;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The AndroidAPS preferences the report agent needs and Nightscout does not store ({@code report.aaps}). Keys are the
 * preference enum names of AndroidAPS 4.0.0 ({@code core/keys/.../DoubleKey.kt}, {@code IntKey.kt},
 * {@code BooleanKey.kt}, {@code UnitDoubleKey.kt}), so the model can look each one up in the source; a few keys without
 * an AAPS preference (plugins, pump) are free text. Each key goes to the agent with its Polish meaning,
 * unit, the AAPS default and the user's value, or "nie podano" when it is empty, so the model never has to guess what
 * a key means. Keys not in the catalog are passed as they are.
 * <p>
 * The insulin (label, DIA, peak, concentration) is not here: AAPS 4 sends it with every Profile Switch
 * ({@code icfg}) and the report reads it from Nightscout. The automations are not here either: the user enters them
 * in the "Automatyzacje" tile ({@link PatientAutomations}).
 */
public final class AapsSettings {

    /** One known preference: AAPS preference key (SharedPreferences), meaning, unit, AAPS 4.0.0 default. */
    public record Entry(String key, String aapsKey, String meaning, String unit, String aapsDefault) {
    }

    public static final List<Entry> CATALOG = List.of(
            new Entry("aps-plugin", null, "algorytm pętli (wtyczka APS): OpenAPS SMB, OpenAPS AutoISF albo AMA", null,
                      null),
            new Entry("sensitivity-plugin", null, "wtyczka wrażliwości (Sensitivity Oref1, AAPS, WeightedAverage)",
                      null, null),
            new Entry("pump", null, "pompa i jej sterownik w AAPS", null, null),
            new Entry("bg-source", null, "źródło glikemii w AAPS (np. BYODA, xDrip+)", null, null),
            new Entry("bg-smoothing", null, "wygładzanie glikemii w AAPS 4 (brak, wykładnicze, UKF)", null, null),
            new Entry("temp-targets", null,
                      "cele tymczasowe używane na co dzień: Eating Soon / Activity / Hypo – cel mg/dl i czas", null,
                      null),
            new Entry("wbt-ecarbs", null,
                      "jak kalkulator wysyła WBT z posiłku do AAPS jako węglowodany rozłożone (eCarbs): część WBT, "
                      + "start, czas trwania, próg; z datą zmiany reguł", null, null),
            new Entry("meal-bolus", null,
                      "jak kalkulator liczy dawkę insuliny do posiłku podaną w odpowiedzi (💉 Dawka): wzór, progi "
                      + "bezpieczeństwa; z datą zmiany", null, null),
            new Entry("ApsMaxBasal", "openapsma_max_basal", "maksymalna baza tymczasowa, jaką pętla może ustawić",
                      "U/h", "1.0"),
            new Entry("ApsSmbMaxIob", "openapsmb_max_iob",
                      "maksymalne IOB (baza + bolusy + SMB); powyżej pętla nie dodaje insuliny", "U", "3.0"),
            new Entry("ApsMaxDailyMultiplier", "openapsama_max_daily_safety_multiplier",
                      "baza tymczasowa najwyżej N × największa baza z profilu", "×", "3.0"),
            new Entry("ApsMaxCurrentBasalMultiplier", "openapsama_current_basal_safety_multiplier",
                      "baza tymczasowa najwyżej N × bieżąca baza z profilu", "×", "4.0"),
            new Entry("ApsUseDynamicSensitivity", "use_dynamic_sensitivity",
                      "Dynamic ISF: ISF liczony z TDD i glikemii; ISF profilu tylko awaryjnie", "true/false",
                      "false"),
            new Entry("ApsDynIsfAdjustmentFactor", "DynISFAdjust",
                      "współczynnik Dynamic ISF: >100% = mocniejsze korekty (niższy ISF), <100% = słabsze", "%",
                      "100"),
            new Entry("ApsDynIsfAdjustSensitivity", "dynisf_adjust_sensitivity",
                      "przy Dynamic ISF: dostosuj wrażliwość (bazę i cel) z porównania TDD 24 h do TDD 7 dni",
                      "true/false", "false"),
            new Entry("ApsUseAutosens", "openapsama_useautosens", "autosens (przy Dynamic ISF nie działa)",
                      "true/false", "true"),
            new Entry("AutosensMin", "autosens_min", "dolna granica współczynnika wrażliwości", "×", "0.7"),
            new Entry("AutosensMax", "autosens_max", "górna granica współczynnika wrażliwości", "×", "1.2"),
            new Entry("ApsSensitivityRaisesTarget", "sensitivity_raises_target",
                      "wykryta wrażliwość podnosi cel", "true/false", "true"),
            new Entry("ApsResistanceLowersTarget", "resistance_lowers_target", "wykryta oporność obniża cel",
                      "true/false", "true"),
            new Entry("ApsUseSmb", "use_smb", "SMB (mikrobolusy) włączone", "true/false", "true"),
            new Entry("ApsUseSmbAlways", "enableSMB_always", "SMB zawsze (nie tylko po węglowodanach)", "true/false",
                      "true"),
            new Entry("ApsUseSmbWithCob", "enableSMB_with_COB", "SMB przy aktywnych węglowodanach (COB)",
                      "true/false", "true"),
            new Entry("ApsUseSmbWithLowTt", "enableSMB_with_temptarget", "SMB przy niskim celu tymczasowym",
                      "true/false", "true"),
            new Entry("ApsUseSmbAfterCarbs", "enableSMB_after_carbs", "SMB przez 6 h po węglowodanach",
                      "true/false", "true"),
            new Entry("ApsUseSmbWithHighTt", "enableSMB_with_high_temptarget",
                      "SMB także przy wysokim celu tymczasowym (≥ 100 mg/dl)", "true/false", "false"),
            new Entry("ApsUseUam", "use_uam", "UAM: pętla wykrywa niezalogowane posiłki", "true/false", "true"),
            new Entry("ApsMaxSmbFrequency", "smbinterval", "minimalny odstęp między SMB", "min", "3"),
            new Entry("ApsMaxMinutesOfBasalToLimitSmb", "smbmaxminutes",
                      "SMB najwyżej tyle minut bieżącej bazy (gdy są COB)", "min", "30"),
            new Entry("ApsUamMaxMinutesOfBasalToLimitSmb", "uamsmbmaxminutes",
                      "SMB najwyżej tyle minut bieżącej bazy przy UAM", "min", "30"),
            new Entry("ApsLgsThreshold", "lgsThreshold",
                      "próg LGS (Low Glucose Suspend): poniżej przewidywanej glikemii pętla wstrzymuje bazę",
                      "mg/dl", "65"),
            new Entry("ApsSmbMin5MinCarbsImpact", "openaps_smb_min_5m_carbimpact",
                      "minimalny wpływ węglowodanów na 5 min, gdy wchłanianie nie jest widoczne", "mg/dl/5 min",
                      "8.0"),
            new Entry("AbsorptionMaxTime", "absorption_maxtime",
                      "maksymalny czas wchłaniania posiłku (potem COB = 0)", "h", "6.0"),
            new Entry("AbsorptionCutOff", "absorption_cutoff", "czas odcięcia wchłaniania węglowodanów", "h", "6.0"),
            new Entry("ApsAlwaysUseShortDeltas", "always_use_shortavg",
                      "zawsze krótka średnia zmian glikemii zamiast delty (przy szumie CGM)", "true/false", "false"),
            new Entry("SafetyMaxBolus", "treatmentssafety_maxbolus", "maksymalny bolus", "U", "3.0"),
            new Entry("SafetyMaxCarbs", "treatmentssafety_maxcarbs", "maksymalna ilość węglowodanów we wpisie", "g",
                      "48"));

    /** Source files worth reading, relative to the repository root (paths of AAPS 4.0.0). */
    static final List<String> SOURCE_FILES = List.of(
            "plugins/aps/src/commonMain/kotlin/app/aaps/plugins/aps/openAPSSMB/DetermineBasalSMB.kt",
            "plugins/aps/src/commonMain/kotlin/app/aaps/plugins/aps/openAPSSMB/OpenAPSSMBPlugin.kt",
            "plugins/sensitivity/src/commonMain/kotlin/app/aaps/plugins/sensitivity/SensitivityOref1Plugin.kt",
            "core/interfaces/src/commonMain/kotlin/app/aaps/core/interfaces/insulin/InsulinType.kt",
            "core/keys/src/commonMain/kotlin/app/aaps/core/keys/DoubleKey.kt",
            "core/keys/src/commonMain/kotlin/app/aaps/core/keys/IntKey.kt",
            "core/keys/src/commonMain/kotlin/app/aaps/core/keys/BooleanKey.kt");

    private AapsSettings() {
    }

    /**
     * Where the agent may read AndroidAPS: the repository at the version tag, raw links to the key files (web fetch
     * opens only URLs that appear in the conversation) and the Dynamic ISF documentation.
     */
    public static Map<String, Object> sources(String version) {
        String tag = version == null || version.isBlank() ? "master" : version.trim();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("wersjaAaps", tag);
        m.put("repozytorium", "https://github.com/nightscout/AndroidAPS/tree/" + tag);
        m.put("pliki", SOURCE_FILES.stream()
                                   .map(f -> "https://raw.githubusercontent.com/nightscout/AndroidAPS/" + tag + "/" + f)
                                   .toList());
        m.put("dokumentacja", List.of("https://androidaps.readthedocs.io/en/latest/DailyLifeWithAaps/DynamicISF.html",
                                      "https://androidaps.readthedocs.io/en/latest/DailyLifeWithAaps/KeyAapsFeatures.html"));
        return m;
    }

    /** The "nowaWersja" field of {@code <aaps>}: a stable release newer than the user's, with where to read about it. */
    public static Map<String, Object> newVersion(AapsReleaseChecker.Update update) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("wersja", update.latest());
        m.put("uzywanaWersja", update.current());
        m.put("notatkiWydan", AapsReleaseChecker.RELEASE_NOTES_URL);
        if (update.releaseUrl() != null && !update.releaseUrl()
                                                   .isBlank()) {
            m.put("wydanieNaGitHubie", update.releaseUrl());
        }
        return m;
    }

    /**
     * Every catalog entry with the user's value ("nie podano" when missing or empty), then any extra key of the
     * configuration. Keys match case-insensitively.
     */
    public static List<Map<String, String>> describe(Map<String, String> configured) {
        Map<String, Map.Entry<String, String>> byKey = new LinkedHashMap<>();
        if (configured != null) {
            configured.forEach((k, v) -> byKey.put(normalize(k), Map.entry(k, v == null ? "" : v)));
        }
        List<Map<String, String>> result = new ArrayList<>();
        for (Entry e : CATALOG) {
            Map.Entry<String, String> found = byKey.remove(normalize(e.key()));
            String value = found == null ? null : found.getValue();
            Map<String, String> m = new LinkedHashMap<>();
            m.put("klucz", e.key());
            if (e.aapsKey() != null) {
                m.put("kluczAaps", e.aapsKey());
            }
            m.put("znaczenie", e.meaning());
            m.put("wartosc", value == null || value.isBlank() ? "nie podano" : value.trim());
            if (e.unit() != null) {
                m.put("jednostka", e.unit());
            }
            if (e.aapsDefault() != null) {
                m.put("domyslnieWAaps", e.aapsDefault());
            }
            result.add(m);
        }
        byKey.values()
             .forEach(kv -> {
                 if (!kv.getValue()
                        .isBlank()) {
                     result.add(Map.of("klucz", kv.getKey(), "wartosc", kv.getValue()
                                                                        .trim()));
                 }
             });
        return result;
    }

    /** Catalog keys with no value in the configuration. */
    public static List<String> missing(Map<String, String> configured) {
        return describe(configured).stream()
                                   .filter(m -> "nie podano".equals(m.get("wartosc")))
                                   .map(m -> m.get("klucz"))
                                   .toList();
    }

    private static String normalize(String key) {
        return key.replaceAll("[^A-Za-z0-9]", "")
                  .toLowerCase(Locale.ROOT);
    }
}
