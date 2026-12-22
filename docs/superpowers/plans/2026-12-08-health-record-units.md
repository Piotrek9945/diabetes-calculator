# Health record units Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let the user pick a lab result's unit; the backend converts it to the type's stored unit before saving.

**Architecture:** A new `HealthRecordUnits` class next to `HealthRecordType` holds, per catalog type, the accepted
alternative units and their linear conversion to the stored unit (`defaultUnit`). `HealthRecordController` converts and
range-checks in the stored unit, rejecting unknown units. `GET /health-record/types` exposes `units`; the web form
shows a unit picker when there is more than one.

**Tech Stack:** Java 17, Spring Boot 3.3, JUnit 5 + AssertJ (`./gradlew test`); React 19 + MUI, `node --test`
(`npm test`) in `diabetes-calculator-web`.

**Spec:** `docs/superpowers/specs/2026-12-08-health-record-units-design.md`

## Global Constraints

- Every catalog type keeps exactly one unit in `health_record`: its `defaultUnit`.
- Converted values are rounded to 2 decimal places (`Math.round(v * 100) / 100.0`).
- A catalog result with a unit outside the accepted list → 400, message
  `Nieznana jednostka „<unit>” dla <label>. Dozwolone: <units joined with ", ">`.
- Unit matching: trim, remove whitespace, lowercase, `µ` (U+00B5) and `μ` (U+03BC) → `u`, on both sides.
- `CUSTOM`, blood pressure and exams without a value: unchanged behaviour.
- User-facing text is Polish; identifiers English.
- docs/ is the source of truth: update `docs/arc42/08-crosscutting-concepts.md` (health-record section) in the same
  commit as the behaviour.

## Review Focus

- Unit typed with Greek mu or ASCII `u` (`umol/l`, `μmol/l`) → accepted as µmol/l (Task 1 test).
- Unit in different case or with spaces (`MMOL/L`, `mmol / l`) → accepted (Task 1 test).
- Value in an alternative unit that is out of range only after conversion (magnesium 5 mmol/l = 12.15 mg/dl) → 400 with
  the range in the stored unit (Task 2 test).
- An exam (`EYE_EXAM`) sent with no value but some unit → still saved, no unit error (Task 2 test).
- Web: picking another test after choosing a unit must not carry the old unit over (Task 3 test: type change resets
  unit).

---

### Task 1: `HealthRecordUnits` – catalog of units and conversion, plus catalog fixes

**Files:**
- Create: `src/main/java/pl/diabetes/calculator/model/entity/HealthRecordUnits.java`
- Modify: `src/main/java/pl/diabetes/calculator/model/entity/HealthRecordType.java` (TSH min 0.001; MAGNESIUM min 0.5;
  B12 description drops "Wynik w pmol/l podziel przez 0,738."; MAGNESIUM description drops "(mmol/l pomnóż przez 2,43)"
  → "Magnez w surowicy." stays with the rest of the sentence)
- Test: `src/test/java/pl/diabetes/calculator/model/entity/HealthRecordUnitsTest.java`

**Interfaces:**
- Produces:
  - `public static List<String> units(HealthRecordType type)` – stored unit first, then alternatives; for types
    without a value (`!isValueRequired()`) and `CUSTOM`: empty list.
  - `public static Optional<Double> toStored(HealthRecordType type, double value, String unit)` – blank/null unit or
    the stored unit → value unchanged (not rounded); an alternative → `value * factor + offset`, rounded to 2 dp;
    unknown unit → `Optional.empty()`.

Conversions (stored = value × factor + offset), from the spec:

| Type | Alternative | factor | offset |
|---|---|---|---|
| HBA1C | mmol/mol | 0.09148 | 2.152 |
| LDL, HDL, TOTAL_CHOL | mmol/l | 38.67 | 0 |
| TG | mmol/l | 88.57 | 0 |
| CREATININE | µmol/l | 1 / 88.4 | 0 |
| UACR | mg/mmol | 8.84 | 0 |
| FT4 | pmol/l | 1 / 12.87 | 0 |
| VITAMIN_D | nmol/l | 1 / 2.496 | 0 |
| HEMOGLOBIN | mmol/l; g/l | 1.611; 0.1 | 0 |
| VITAMIN_B12 | pmol/l | 1 / 0.738 | 0 |
| FOLATE | nmol/l | 1 / 2.266 | 0 |
| MAGNESIUM | mmol/l | 2.43 | 0 |
| TSH | µIU/ml | 1 | 0 |
| FERRITIN | µg/l | 1 | 0 |
| PLATELETS | 10⁹/l | 1 | 0 |
| POTASSIUM | mEq/l | 1 | 0 |

- [ ] **Step 1: Write failing tests** (`HealthRecordUnitsTest`)

```java
@Test void storedUnitFirstThenAlternatives() {
    assertThat(HealthRecordUnits.units(MAGNESIUM)).containsExactly("mg/dl", "mmol/l");
    assertThat(HealthRecordUnits.units(HEMOGLOBIN)).containsExactly("g/dl", "mmol/l", "g/l");
    assertThat(HealthRecordUnits.units(ALT)).containsExactly("U/l");
    assertThat(HealthRecordUnits.units(EYE_EXAM)).isEmpty();
    assertThat(HealthRecordUnits.units(CUSTOM)).isEmpty();
}
@Test void convertsToStoredUnit() {
    assertThat(HealthRecordUnits.toStored(MAGNESIUM, 0.9, "mmol/l")).contains(2.19);
    assertThat(HealthRecordUnits.toStored(LDL, 3.0, "mmol/l")).contains(116.01);
    assertThat(HealthRecordUnits.toStored(TG, 1.0, "mmol/l")).contains(88.57);
    assertThat(HealthRecordUnits.toStored(HBA1C, 53.0, "mmol/mol")).contains(7.0);
    assertThat(HealthRecordUnits.toStored(VITAMIN_D, 75.0, "nmol/l")).contains(30.05);
    assertThat(HealthRecordUnits.toStored(VITAMIN_B12, 400.0, "pmol/l")).contains(542.01);
    assertThat(HealthRecordUnits.toStored(HEMOGLOBIN, 150.0, "g/l")).contains(15.0);
    assertThat(HealthRecordUnits.toStored(TSH, 2.5, "µIU/ml")).contains(2.5);
}
@Test void storedOrBlankUnitKeepsValue() {
    assertThat(HealthRecordUnits.toStored(MAGNESIUM, 2.064, "mg/dl")).contains(2.064);
    assertThat(HealthRecordUnits.toStored(MAGNESIUM, 2.064, null)).contains(2.064);
    assertThat(HealthRecordUnits.toStored(MAGNESIUM, 2.064, " ")).contains(2.064);
}
@Test void matchesUnitLoosely() {
    assertThat(HealthRecordUnits.toStored(MAGNESIUM, 1.0, "MMOL/L")).contains(2.43);
    assertThat(HealthRecordUnits.toStored(MAGNESIUM, 1.0, " mmol / l ")).contains(2.43);
    assertThat(HealthRecordUnits.toStored(CREATININE, 88.4, "umol/l")).contains(1.0);
    assertThat(HealthRecordUnits.toStored(CREATININE, 88.4, "μmol/l")).contains(1.0); // Greek mu
}
@Test void rejectsUnknownUnit() {
    assertThat(HealthRecordUnits.toStored(MAGNESIUM, 1.0, "mEq/l")).isEmpty();
    assertThat(HealthRecordUnits.toStored(ALT, 30.0, "µkat/l")).isEmpty();
}
@Test void everyValueTypeHasItsStoredUnitFirst() {
    for (HealthRecordType t : HealthRecordType.catalog()) {
        if (t.isValueRequired()) assertThat(HealthRecordUnits.units(t)).first().isEqualTo(t.getDefaultUnit());
    }
}
```

- [ ] **Step 2: Run** `./gradlew test --tests '*HealthRecordUnitsTest'` – expected: compilation failure.
- [ ] **Step 3: Implement `HealthRecordUnits`** – a private `record Conversion(String unit, double factor, double offset)`
  and a static `EnumMap<HealthRecordType, List<Conversion>>` filled from the table above; a private
  `normalize(String)` per Global Constraints. Make the `HealthRecordType` catalog fixes in the same step.
- [ ] **Step 4: Run** `./gradlew test --tests '*HealthRecordUnitsTest'` – expected: PASS.
- [ ] **Step 5: Commit** – `Health records: unit catalog and conversion to the stored unit`.

### Task 2: Controller converts, validates in the stored unit; types API exposes `units`

**Files:**
- Modify: `src/main/java/pl/diabetes/calculator/controller/HealthRecordController.java` (`add`, `validate`, javadoc of
  `unit`)
- Modify: `src/main/java/pl/diabetes/calculator/report/HealthRecordTypeService.java` (`TypeView`, `view`)
- Modify: `docs/arc42/08-crosscutting-concepts.md` (health-record section: replace "value in another unit is stored as
  sent" with the conversion rule and the 400 for unknown units; add `units` to the `/health-record/types` field list;
  "magnesium (mmol/l)" → "magnesium (mg/dl)")
- Test: `src/test/java/pl/diabetes/calculator/controller/HealthRecordControllerTest.java`,
  `src/test/java/pl/diabetes/calculator/report/HealthRecordTypeServiceTest.java`

**Interfaces:**
- Consumes: `HealthRecordUnits.units`, `HealthRecordUnits.toStored` (Task 1).
- Produces: `TypeView` gets a last component `List<String> units` (catalog value types: `HealthRecordUnits.units(t)`;
  BP: `List.of("mmHg")`; exams and `CUSTOM`: `List.of()`); the existing shorter constructors pass `List.of()` or the
  computed list so current call sites compile. JSON field name `units`.

- [ ] **Step 1: Write failing tests**
  - In `HealthRecordControllerTest`, replace `catalogTypesAreCheckedForRangeAndRejectText`'s magnesium/B12 part and add:
    - `MAGNESIUM 0.9 "mmol/l"` → 201; saved record has `value 2.19`, `unit "mg/dl"`.
    - `MAGNESIUM 2.06 null` → 201; saved `unit "mg/dl"`, `value 2.06`.
    - `MAGNESIUM 5.0 "mmol/l"` → 400, body contains `poza zakresem 0.5–7 mg/dl`.
    - `VITAMIN_B12 400.0 "pmol/l"` → 201; saved `value 542.01`, `unit "pg/ml"`.
    - `MAGNESIUM 2.0 "mEq/l"` → 400, body equals `Nieznana jednostka „mEq/l” dla magnez. Dozwolone: mg/dl, mmol/l`.
    - `EYE_EXAM null "cm"` → 201 (no unit check without a value).
    - `CUSTOM` with `unit "mmol/l"` keeps `"mmol/l"` (existing custom test may already cover; assert unit).
  - In `HealthRecordTypeServiceTest`: the `MAGNESIUM` view has `units` `["mg/dl", "mmol/l"]`; `ALT` has `["U/l"]`;
    `EYE_EXAM` has `[]`.
- [ ] **Step 2: Run** `./gradlew test --tests '*HealthRecordControllerTest' --tests '*HealthRecordTypeServiceTest'` –
  expected: FAIL.
- [ ] **Step 3: Implement** – for a catalog type with a non-null value: resolve `toStored`; empty → the unknown-unit
  message (label = `type.getLabel()`); otherwise range-check the converted value (range message unchanged, in the
  stored unit) and save the converted value with `unit = defaultUnit`. Remove the "only when default unit" skip of the
  range check. Catalog types without a value keep today's unit handling. Update the docs file.
- [ ] **Step 4: Run** `./gradlew test` – expected: BUILD SUCCESSFUL, all tests pass.
- [ ] **Step 5: Commit and push** – `Health records: convert alternative units on save, expose units`; push `master`.

### Task 3: Web form unit picker (`diabetes-calculator-web`)

**Files:**
- Modify: `src/healthRecord.js` (`buildHealthRecordRequests`, header comment: types now carry `units`)
- Modify: `src/HealthRecords.jsx` (unit `Select` next to "Wynik"; reset `unit` when `type` changes)
- Test: `src/healthRecord.test.js`

**Interfaces:**
- Consumes: `units: string[]` on each type from `GET /health-record/types` (Task 2); first = stored unit.
- Produces: catalog value requests carry `unit: form.unit || type.unit`.

- [ ] **Step 1: Write failing tests** in `src/healthRecord.test.js`:
  - `mg = {type: 'MAGNESIUM', label: 'Magnez', unit: 'mg/dl', units: ['mg/dl', 'mmol/l'], min: 0.5, max: 7, valueRequired: true}`
  - form `{type: 'MAGNESIUM', value: '0,85', unit: 'mmol/l', date: <past>}` → one request
    `{type: 'MAGNESIUM', value: 0.85, unit: 'mmol/l'}`, no error (client range check skipped for a non-stored unit:
    the backend checks after conversion).
  - same with `value: '0,3', unit: ''` → error `Magnez: wartość poza zakresem 0.5–7` (stored unit keeps the client check).
  - same with `value: 'abc', unit: 'mmol/l'` → error `Podaj wartość: Magnez`.
  - type change resets unit: export `formAfterTypeChange(form, newType) → {...form, type: newType, unit: ''}` and test
    it.
- [ ] **Step 2: Run** `npm test` – expected: FAIL.
- [ ] **Step 3: Implement** – in `buildHealthRecordRequests` use `unit = (form.unit || type.unit)`; run `checkRange`
  only when `unit === type.unit`, else only require a parsed number. In `HealthRecords.jsx`, `update('type')` uses
  `formAfterTypeChange`; when `type.units?.length > 1` render an MUI `Select` labelled "Jednostka" (value
  `form.unit || type.unit`, items from `type.units`) in a row with "Wynik" and drop that field's `helperText`;
  otherwise keep `helperText={type.unit}`. The "Zapisane teraz" line shows the value with the chosen unit (already via
  `formatRecordValue(requests[0])`).
- [ ] **Step 4: Run** `npm test` and `npm run lint` – expected: all pass, no lint errors.
- [ ] **Step 5: Commit and push** – `Health records: unit picker with conversion on the backend`; push `master`.
