package pl.diabetes.calculator.model.entity;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static pl.diabetes.calculator.model.entity.HealthRecordType.*;

/**
 * Units a catalog result may be entered in. Each type is stored in its {@link HealthRecordType#getDefaultUnit()}; an
 * alternative unit is converted on save: {@code stored = value × factor + offset}, rounded to 2 decimal places. A unit
 * that is the same under another name (factor 1, e.g. µIU/ml = mIU/l) keeps the value unrounded: TSH can be 0.004.
 */
public final class HealthRecordUnits {

    private record Conversion(String unit, double factor, double offset) {
        Conversion(String unit, double factor) {
            this(unit, factor, 0);
        }
    }

    private static final Map<HealthRecordType, List<Conversion>> ALTERNATIVES = new EnumMap<>(HealthRecordType.class);

    static {
        ALTERNATIVES.put(HBA1C, List.of(new Conversion("mmol/mol", 0.09148, 2.152)));
        ALTERNATIVES.put(LDL, List.of(new Conversion("mmol/l", 38.67)));
        ALTERNATIVES.put(HDL, List.of(new Conversion("mmol/l", 38.67)));
        ALTERNATIVES.put(TOTAL_CHOL, List.of(new Conversion("mmol/l", 38.67)));
        ALTERNATIVES.put(TG, List.of(new Conversion("mmol/l", 88.57)));
        ALTERNATIVES.put(CREATININE, List.of(new Conversion("µmol/l", 1 / 88.4)));
        ALTERNATIVES.put(UACR, List.of(new Conversion("mg/mmol", 8.84)));
        ALTERNATIVES.put(FT4, List.of(new Conversion("pmol/l", 1 / 12.87)));
        ALTERNATIVES.put(VITAMIN_D, List.of(new Conversion("nmol/l", 1 / 2.496)));
        ALTERNATIVES.put(HEMOGLOBIN, List.of(new Conversion("mmol/l", 1.611), new Conversion("g/l", 0.1)));
        ALTERNATIVES.put(VITAMIN_B12, List.of(new Conversion("pmol/l", 1 / 0.738)));
        ALTERNATIVES.put(FOLATE, List.of(new Conversion("nmol/l", 1 / 2.266)));
        ALTERNATIVES.put(MAGNESIUM, List.of(new Conversion("mmol/l", 2.43)));
        ALTERNATIVES.put(TSH, List.of(new Conversion("µIU/ml", 1)));
        ALTERNATIVES.put(FERRITIN, List.of(new Conversion("µg/l", 1)));
        ALTERNATIVES.put(PLATELETS, List.of(new Conversion("10⁹/l", 1)));
        ALTERNATIVES.put(POTASSIUM, List.of(new Conversion("mEq/l", 1)));
    }

    private HealthRecordUnits() {
    }

    /** The stored unit first, then the alternatives; empty for exams without a value and {@code CUSTOM}. */
    public static List<String> units(HealthRecordType type) {
        if (!type.isValueRequired()) {
            return List.of();
        }
        List<String> units = new ArrayList<>();
        units.add(type.getDefaultUnit());
        ALTERNATIVES.getOrDefault(type, List.of())
                    .forEach(c -> units.add(c.unit()));
        return units;
    }

    /**
     * The value in the stored unit: unchanged for a blank or the stored unit, converted and rounded to 2 decimal
     * places for an alternative (unrounded for a same-unit alias), empty for a unit the type does not accept.
     */
    public static Optional<Double> toStored(HealthRecordType type, double value, String unit) {
        if (unit == null || unit.isBlank() || normalize(unit).equals(normalize(type.getDefaultUnit()))) {
            return Optional.of(value);
        }
        return ALTERNATIVES.getOrDefault(type, List.of())
                           .stream()
                           .filter(c -> normalize(c.unit()).equals(normalize(unit)))
                           .findFirst()
                           .map(c -> c.factor() == 1 && c.offset() == 0 ? value
                                   : Math.round((value * c.factor() + c.offset()) * 100) / 100.0);
    }

    /** Case, spaces and µ/μ/u differences do not matter: "μmol / L" matches "µmol/l". */
    private static String normalize(String unit) {
        return unit.replaceAll("\s", "")
                   .toLowerCase(Locale.ROOT)
                   .replace('µ', 'u')
                   .replace('μ', 'u');
    }
}
