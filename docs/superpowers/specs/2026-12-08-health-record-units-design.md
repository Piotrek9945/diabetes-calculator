# Health record units: choice and conversion

Approved by the user on 2026-12-08.

## Intent

Lab results come in different units depending on the lab (e.g. magnesium in mg/dl or mmol/l). A result entered in the
wrong unit is stored as if it were in the default one, which happened with magnesium (2.06 mg/dl stored as mmol/l).
The user wants to pick the unit when adding a result; the backend converts it to the unit stored in the database, so
every catalog type keeps one unit in `health_record`.

## Goals

- Each catalog type in `HealthRecordType` has its stored unit (`defaultUnit`) plus a list of accepted alternative
  units with a conversion to the stored unit.
- The web form shows a unit picker only for types with more than one unit; default is the stored unit.
- `POST /health-record`: a catalog result in an alternative unit is converted, rounded and stored in the stored unit;
  the range check runs after conversion.
- A catalog result in a unit outside the list is rejected (400) with the accepted units in the message
  (user's decision). Unit matching is case-insensitive and trims whitespace.
- Catalog fixes from the review: TSH min 0.01 → 0.001; magnesium min 1.0 → 0.5 mg/dl; drop the manual conversion hints
  from the B12 and magnesium descriptions.

## Non-goals

- No migration: all stored catalog records already use the stored unit (checked 2026-12-08).
- `CUSTOM` tests keep a free-text unit, no conversion.
- No change to how reports read the values.

## Units

| Type | Stored | Alternatives (to stored) |
|---|---|---|
| HBA1C | % | mmol/mol: % = mmol/mol × 0.09148 + 2.152 |
| LDL, HDL, TOTAL_CHOL | mg/dl | mmol/l × 38.67 |
| TG | mg/dl | mmol/l × 88.57 |
| CREATININE | mg/dl | µmol/l ÷ 88.4 |
| UACR | mg/g | mg/mmol × 8.84 |
| FT4 | ng/dl | pmol/l ÷ 12.87 |
| VITAMIN_D | ng/ml | nmol/l ÷ 2.496 |
| HEMOGLOBIN | g/dl | mmol/l × 1.611; g/l ÷ 10 |
| VITAMIN_B12 | pg/ml | pmol/l ÷ 0.738 |
| FOLATE | ng/ml | nmol/l ÷ 2.266 |
| MAGNESIUM | mg/dl | mmol/l × 2.43 |
| TSH | mIU/l | µIU/ml × 1 |
| FERRITIN | ng/ml | µg/l × 1 |
| PLATELETS | tys./µl | 10⁹/l × 1 |
| POTASSIUM | mmol/l | mEq/l × 1 |

## Approaches

- **Backend catalog owns units and conversion (picked).** One source of truth; any API client (web, Home Assistant)
  gets the same conversion and validation; the type list API exposes the units to the form.
- Conversion in the web form only: rejected, other clients would bypass it and the catalog would be duplicated.

## Builder's calls

- Converted values are rounded to 2 decimal places.
- The type API (`TypeView`) gains a `units` list (stored unit first); the request keeps its `unit` field.
- Blood pressure, exams and custom tests are unchanged.
