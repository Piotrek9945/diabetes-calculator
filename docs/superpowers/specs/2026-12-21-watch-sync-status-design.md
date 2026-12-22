# Status synchronizacji danych z zegarka (Statystyki → Inne)

## Cel
Komunikat raportu „brak kroków z podziałem na minuty – sprawdź synchronizację” wraca. Użytkownik ma widzieć w aplikacji
„Cukrzyca”, czy i kiedy dane z zegarka dotarły, oraz czy są kroki godzinowe – osobno dla każdego źródła.

## Źródła
- **Telefon**: aplikacja `diabetes-calculator-mobile` (Health Connect + Samsung Health Data SDK; tylko SDK daje kroki
  godzinowe, razem z `activeMinutes`). Zapis przez `POST /wearable-daily`.
- **Home Assistant**: nocne kopiowanie zakończonego dnia (`HomeAssistantWearableSync`), kroki godzinowe jako przyrosty.

## Zakres
1. Backend: kolumny w `wearable_daily` (`ddl-auto: update`, nullable): `phone_synced_at`, `ha_synced_at`,
   `hours_source` (PHONE / HOME_ASSISTANT: kto zapisał godziny). Wypełniane przy zapisie z telefonu i przy kopiowaniu z HA.
2. Backend: `GET /wearable-daily/status` → lista źródeł: `{source, lastSync, lastHourlyStepsDate}`.
   Kroki godzinowe liczą się tylko, gdy nie są „płaskie” (`ActivityByHour.flatSteps`). Stare wiersze: źródło godzin =
   PHONE, jeśli któraś godzina ma `activeMinutes`; ostatnia synchronizacja telefonu = najnowsze `updated_at` do czasu
   pierwszego nowego zapisu.
3. Backend: HA dopisuje kroki do godzin z telefonu, którym brakuje kroków (dziś nie robi nic, gdy godziny nie są puste).
   Źródło godzin pozostaje PHONE; HA zapisuje tylko brakujące wartości `steps`.
4. Aplikacja: ostatnia zakładka „Inne” w „Statystykach”, karta „Dane z zegarka”, wiersz na źródło:
   „Telefon: ostatnia synchronizacja dziś 09:25, kroki godzinowe do 21.12”. Pomarańczowa, gdy synchronizacja starsza niż
   2 dni lub brak kroków godzinowych z ostatnich 2 dni; podaje przyczynę (tryb deweloperski Samsung Health, uśpiona
   aplikacja) i przycisk do ekranu „Dane z zegarka”.

## Nie robimy
Zmiany tekstów raportu ani logiki AI; zmiany sposobu odczytu z Samsung Health.

## Podejścia
- A (wybrane): kolumny źródła w bazie + endpoint statusu. Trwałe, dokładne per źródło.
- B: wyliczanie z samych danych (`activeMinutes` = telefon). Bez zmiany schematu, ale nie daje czasu synchronizacji.
- C: tylko data z `updated_at`. Nie odróżnia źródeł ani braku kroków godzinowych.
Wybór: A (zatwierdzone przez użytkownika razem z wyświetlaniem per źródło i świeżości kroków godzinowych).
