# Raporty: tygodniowy (cukrzyca) i miesięczny (zdrowie)

Stan na 2026-12-08, po zmianach z tego dnia: ustawienia AAPS w przedziałach 1-godzinnych, cały profil dobowy z
Nightscout, katalog `report.aaps`, dostęp agenta do kodu AndroidAPS i nowy układ pierwszej wiadomości. Dokument
opisuje, jak działają oba raporty AI, co dostaje model, jak raporty się nawzajem zasilają, co zostało poprawione i co
jeszcze warto poprawić. Szczegóły techniczne (endpointy, tabele, katalog badań) są
w arc42: [§8.12](arc42/08-crosscutting-concepts.md#812-weekly-glucose-report),
[§8.13](arc42/08-crosscutting-concepts.md#813-monthly-health-report),
[§8.14](arc42/08-crosscutting-concepts.md#814-supplements-and-medications).

Ścieżki klas są względne do `src/main/java/pl/diabetes/calculator/report/`.

---

## Oba raporty

### Przyjęte zasady działania

1. **Liczby liczy kod, model tylko interpretuje.** Każda liczba w raporcie pochodzi z Javy: z pierwszej wiadomości
   albo z narzędzi. Model nie przelicza statystyk i nie zmyśla wartości. W raporcie miesięcznym kod ustala też status
   każdego obszaru (🟢🟡🔴⚪), a model może go tylko objaśnić.
2. **Model niczego nie zmienia.** Sugeruje zmiany, a decyzję podejmuje użytkownik lub diabetolog. Zmiany ustawień
   pompy proponuje tylko raport tygodniowy: najwyżej 10–20% naraz, jedną zmianę na raz, z obserwacją przez kilka dni.
3. **Najpierw bezpieczeństwo.** Hipoglikemie, szczególnie nocne i < 54, idą przed TIR. Raporty nie stawiają diagnoz,
   a przy niepokojących wynikach odsyłają do lekarza.
4. **Korelacja to nie przyczyna.** Przy każdym wniosku model podaje liczbę próbek (posiłków, dni, godzin). Przy małej
   próbie pisze ostrożnie albo pomija wniosek. Istotność (95% przedział bootstrap) liczy kod.
5. **Czytelnik na pierwszym miejscu.** `summary` zaczyna się od tego, co poszło dobrze, potem idzie największe ryzyko
   i na końcu jedna rzecz do skupienia. Dokładnie jedna zmiana ustawień na tydzień (`weeklyChange`, pierwsza sekcja
   maila „Zmiana w ustawieniach na ten tydzień”: obszar, gdzie, obecna → nowa wartość, dlaczego, jak sprawdzimy;
   albo „brak zmiany”), żeby następny raport mógł ocenić jej skutek. Najwyżej 3 działania (`actions`) w formie „jeśli/kiedy X, to Y”, najwyżej
   1–2 rzeczy podane jako pilne i najwyżej 3 pytania. Terminy techniczne model krótko objaśnia, a przy celu podaje,
   skąd on jest.
6. **Rozliczalność.** Następny raport ocenia w `progress` działania poprzedniego: lepiej / bez zmian / gorzej / brak
   danych. Nie powtarza w kółko rad, które nie działają.
7. **Badania według kalendarza z kodu.** Terminy liczy `PreventiveCareCalendar`. Badania laboratoryjne model zaleca
   tylko jako jeden pakiet z `labVisit` (`LabVisitPlanner`): nie częściej niż co 6 miesięcy i nie przed terminem
   wizyty. Nigdy nie zaleca badania, które jest aktualne.
8. **Raport bez AI nadal wychodzi.** Gdy agent zawiedzie (błąd, odmowa, ucięta odpowiedź, zły JSON), mail idzie ze
   statystykami ze statusem `SENT_WITHOUT_AI`. Nightscout albo SMTP nie działa → status `FAILED`. Dostępność poczty
   jest sprawdzana przed płatnym wywołaniem AI.
9. **Spójność między raportami.** Raport tygodniowy dostaje skrót ostatniego miesięcznego. Miesięczny czyta raporty
   tygodniowe i nie podważa ich bez powodu w danych. Ustawienia pompy należą wyłącznie do raportu tygodniowego.
10. **Pytania i odpowiedzi.** Pytania z raportu użytkownik odpowiada w kafelku „Pytania z raportu 💬”. Następny raport
    tego samego typu dostaje je razem z odpowiedziami i nie pyta ponownie o to, na co użytkownik już odpowiedział.
11. **Styl.** Po polsku, na „Ty”, życzliwie i konkretnie, bez moralizowania i bez powtarzania tabel, które i tak są w
    mailu.

### Jak działa agent (wspólne dla obu)

`agent/AgentLoop.java` to jedna pętla narzędziowa dla obu raportów.

| Cecha            | Raport tygodniowy                     | Raport miesięczny                              |
|------------------|---------------------------------------|------------------------------------------------|
| Model            | `claude-opus-5-5` (`report.model`)    | ten sam                                         |
| Effort           | `high` (`report.effort`)              | `high` (`report.monthly.effort`, do 8.12 `xhigh`) |
| max_tokens       | 20 000 (thinking wlicza się w limit)  | 64 000                                          |
| Tury (wywołania) | 15                                    | 20 na etap, są 2 etapy                          |
| Timeout          | 600 s                                 | 900 s                                           |
| Narzędzia        | 13 (`ReportTools`) + web search i web fetch (kod AndroidAPS) | 8 (`HealthReportTools`)       |
| Obraz            | wykres profilu dobowego (PNG) w pierwszej wiadomości | brak                              |
| Odpowiedź        | 1× structured output (`AiAnalysis`)   | 2× structured output (`HealthAnalysis` + `nutrition`) |

- Thinking jest adaptacyjne (domyślne dla Opus 5.5). Wywołania są streamowane.
- Prompt systemowy jest statyczny, bez dat, więc trafia do cache. Drugi znacznik cache obejmuje rosnącą rozmowę między
  turami. Cache działa tylko w obrębie jednego uruchomienia, bo raporty są co tydzień i co miesiąc.
- Narzędzia nie są `strict`: 13 ścisłych narzędzi razem ze schematem odpowiedzi przekracza limit gramatyki API.
- W przedostatniej turze wynik narzędzi zawiera prośbę „Limit narzędzi wyczerpany. Napisz teraz odpowiedź końcową”.
  Ostatnia tura ma `tool_choice: none`.
- Odmowy obsługuje beta `server-side-fallback-2026-07-01`.
- **Kod AndroidAPS (tylko tydzień).** Agent ma narzędzia serwerowe `web_search` (najwyżej 3 wyszukiwania, $0,01
  każde) i `web_fetch` (najwyżej 4 strony, do 30 tys. tokenów każda), ograniczone do `github.com`,
  `raw.githubusercontent.com` i `androidaps.readthedocs.io`. Wersję AAPS podaje `report.aaps-version` (4.0.0), a
  pierwsza wiadomość zawiera linki do repozytorium w tej wersji i do 7 kluczowych plików (`AapsSettings.SOURCE_FILES`),
  bo web fetch otwiera tylko adresy, które padły w rozmowie. Prompt każe sięgać do kodu tylko wtedy, gdy znaczenie
  ustawienia nie wynika z danych. Odpowiedź `pause_turn` (długa praca narzędzi serwera) pętla po prostu kontynuuje.
- **Nowa wersja AAPS (tylko tydzień).** Przy każdym raporcie `AapsReleaseChecker` pyta GitHub API
  (`report.aaps-release-url`, domyślnie `releases/latest`, bez pre-releases; pusty = bez sprawdzania) o ostatnie
  stabilne wydanie i porównuje je liczbowo z `report.aaps-version`. Jest to darmowe, bez AI; błąd GitHuba = brak
  informacji, raport idzie dalej. Gdy wydanie jest nowsze: (1) `<aaps>` w pierwszej wiadomości dostaje pole
  `nowaWersja` (wersja, używana wersja, link do notatek wydań na readthedocs i do wydania na GitHubie), a prompt każe
  przeczytać notatki od wersji użytkownika i ocenić, czy trzeba coś zmienić; wniosek agent wpisuje w `aapsUpdate`
  (pusty tekst bez nowej wersji). Od 21.12.2026, gdy wcześniejszy raport ocenił już tę samą parę wersji, `nowaWersja`
  ma `ocenaZPoprzedniegoRaportu` (data, tekst) i agent przepisuje ocenę bez ponownego pobierania notatek (web fetch
  kosztował ok. $0.15–0.20 na raport); (2) mail ma na górze żółty blok „Nowa wersja AndroidAPS” z linkami, także przy
  `SENT_WITHOUT_AI` (wtedy z informacją, że analiza zmian jest niedostępna). Po aktualizacji AAPS na telefonie zmień
  `report.aaps-version` ręcznie, bo tylko Ty znasz zainstalowaną wersję.
- **Pierwsza wiadomość jest zapisywana** w kolumnie `first_message` (`weekly_report`, `monthly_health_report`), żeby
  dało się odtworzyć, co model widział, i porównywać wersje promptu na tych samych danych.
- Koszt liczony jest z użycia tokenów i cen z `report.*-usd-per-mtok`. Pokazuje go stopka maila i zapisuje tabela.
  Realne koszty do 8.12: tydzień $0,43–0,73; miesiąc $0,53, a nieudany przebieg bez AI kosztował $0,83. Po zmianach z
  8.12: tydzień $0,67 (2 tury, 3 wywołania narzędzi, bez web search/fetch; pierwsza tura ok. 52 tys. tokenów wejścia
  z wykresem), miesiąc $2,38 (`xhigh`, 6 tur, 24 wywołania narzędzi).
- **Porównanie effortu (8.12, tydzień, te same dane z Nightscout, bez bazy produkcyjnej):** `medium` $0,45, `high`
  $0,64. Oba dały podobne podsumowanie, 3 działania i podniesienie celu w nocy 90–100 → 100–110. Tylko `high`
  wskazał przyczynę nocnych hipo w ustawieniach (`ApsUseSmbWithHighTt` true → false) i zaproponował drugi przedział
  celu, a `medium` zostawił warunkowe „na razie bez zmian” dla bazy i Dynamic ISF. Zostaje `high`, bo różnica to
  ok. $0,20 tygodniowo, a lepsza diagnoza ustawień jest celem raportu.
- **Porównanie effortu (8.12, miesiąc, okres 09.11–08.12, dane z bazy produkcyjnej tylko do odczytu,
  `LiveMonthlyReportTest`):** `high` $1,39 (17 wywołań narzędzi), `xhigh` $2,30 (18). Treść prawie ta sama: te same
  3 działania (pakiet badań, tydzień pomiarów ciśnienia według ESC, koniec jedzenia o 22:00), te same pytania, ta sama
  witamina D 2000 IU, 3–4 powiązania z `compare_days`. `xhigh` dodał tylko obserwację o trzech nocach z hipo z rzędu.
  Od 8.12 raport miesięczny działa na `high`.

### Dane wspólne dla obu raportów

| Dane                         | Źródło                                         | Zakres czasu                         | Postać w prompcie |
|------------------------------|------------------------------------------------|--------------------------------------|-------------------|
| Fakty o pacjencie            | `report.patient` w `application.yml`           | stałe                                | JSON: płeć (`sex`), typ cukrzycy, rok urodzenia, rok rozpoznania, palenie, choroby współistniejące. Leki i suplementy przyjmowane teraz (oba raporty) pochodzą z kafelka „Suplementy i leki” (tabela `supplement`, `PatientMedications`): nazwa, dawka, pora, od kiedy; nic nie wpisane = „brak wpisanych…”. Miesięczny dodaje wzrost 175 cm. |
| Profil terapii               | Nightscout: ostatni `Profile Switch` (`profileJson`, `icfg`, `timeshift`), awaryjnie magazyn profili | dzień końca okresu | nazwa, procent, przesunięcie, insulina (nazwa, DIA, szczyt, stężenie z `icfg`), dobowa baza i 24 wiersze godzinowe: baza, IC, ISF, cel dolny i górny (już przeskalowane procentem i przesunięte) |
| CGM, zabiegi, posiłki, notatki | Nightscout API v3, `meal_history`, `profile_note` | 90 dni (`report.history-days`) + 1 dzień kontekstu | zawsze agregaty, nigdy surowe odczyty. Najdrobniejsza postać to dzień godzina po godzinie (`get_day_details`). |
| Stan pętli AAPS              | Nightscout `devicestatus`                      | 28 dni (`report.loop-days`)          | mediany i percentyle autosens (SENS%), ISF pętli (VSENS) / ISF profilu, IOB, IOB z bazy, COB, aktywność insuliny, odchylenie Dev, % czasu w zamkniętej pętli; 24 bloki 1-godzinne, dni. AAPS wysyła każdy przebieg dwa razy (przed i po wykonaniu, ten sam `suggested.timestamp`), więc stany są deduplikowane po czasie. Dokumenty bez wyniku pętli, ale ze statusem (np. „Pętla wstrzymana”), liczą się tylko do statusu. |
| Zegarek                      | `wearable_daily` (Health Connect; z Samsung Health przez SDK: kroki i minuty aktywności na godzinę, wynik snu i energii, kalorie, czas aktywności, piętra) | tydz.: 90 dni; mies.: 180 dni        | wiersze dzienne i średnie |
| Samopoczucie                 | `wellbeing_checkin` (kafelek „Samopoczucie”, raz w tygodniu) | 26 tygodni                | tydz.: `<samopoczucie>` (tydzień raportu albo ostatni wypełniony do 14 dni wstecz, z dopiskiem; +3 poprzednie); oba: czynnik „gorszy dzień (samopoczucie)” i miara `gorszyDzien`; mies.: obszar „Samopoczucie” i `get_wellbeing` |
| Wyniki badań                 | `health_record`                                | cała historia                        | tydz.: najnowszy wynik każdego typu z terminem; mies.: tylko terminy w pierwszej wiadomości, wartości w `get_health_records` |
| Terminy badań i wizyta w laboratorium | `PreventiveCareCalendar`, `LabVisitPlanner` | liczone na dzień raportu          | statusy i daty |

**Ważne:** historia Nightscout zaczyna się 2026-11-28. Do końca lutego 2027 okna „90 dni” i „28 dni” obejmują w
praktyce tylko tyle dni, ile jest danych (7.12 to było 10 dni). Analizy czynników i produktów mają więc na razie
bardzo mało próbek.

### Jak raporty się nawzajem zasilają (pamięć)

| Kto czyta                    | Co czyta                                                     | Ile i z jakiego okresu |
|------------------------------|--------------------------------------------------------------|------------------------|
| Tydzień, `<poprzedni_raport>` | ostatni `SENT`: data, `actions`, `progress`, `settingsRecommendations` (rejestr działań do rozliczenia) | 1 raport |
| Tydzień, `<odpowiedzi>`      | pytania ostatniego raportu tygodniowego `SENT` z odpowiedziami | 1 raport |
| Tydzień, `<juz_mowilem>`     | `dietTips` i `lifestyleTips` z datą raportu                    | 2 ostatnie raporty |
| Tydzień, `<raport_miesieczny>` | ostatni miesięczny `SENT`: `summary`, `actions`, same tytuły `lessons`, `doctorTopics` | 1 raport |
| Tydzień, `<samopoczucie>` | ankieta tygodnia raportu (albo ostatnia z 14 dni) i 3 poprzednie | 4 tygodnie |
| Tydzień, `get_previous_reports(count)` | `summary`, `actions`, `progress`, `settingsRecommendations`, `mealFindings`, `dietTips`, `lifestyleTips`, `observations`, pytania z odpowiedziami, liczby tygodnia (`tydzien`); bez powtórek z pierwszej wiadomości: najnowszy raport bez `actions`/`progress`/`settingsRecommendations` (są w `<poprzedni_raport>`), 2 najnowsze bez wskazówek (są w `<juz_mowilem>`) | do 8 `SENT`/`SENT_WITHOUT_AI`, jeden na datę (najnowszy przebieg), z 16 ostatnio utworzonych |
| Miesiąc, pierwsza wiadomość  | `summary` każdego raportu tygodniowego z okresu               | raporty z dat w okresie |
| Miesiąc, `<odpowiedzi>`      | pytania ostatniego miesięcznego `SENT` z odpowiedziami        | 1 raport |
| Miesiąc, `get_weekly_reports` | pełny JSON analizy AI raportów tygodniowych z odpowiedziami (bez liczb) | 12 tygodni wstecz od końca okresu (co najmniej cały okres) |
| Miesiąc, `get_previous_monthly` | pełny JSON analizy AI (z `nutrition`), scorecard (bez liczb), pytania z odpowiedziami | do 12 raportów, które **kończą się przed początkiem okresu**, jeden na okres, od najnowszego okresu |
| Miesiąc, `nutrition.pastRecommendations` | zalecenia suplementów z decyzjami użytkownika | z 12 wcześniejszych raportów miesięcznych |
| Formularz badań              | `checksToRecord` z tygodnia i `nutrition.testsToDo` z miesiąca | najnowszy z 4 tygodniowych; miesięczny do 62 dni wstecz |

### Rozumienie danych: co poprawiono 8.12

- **Słownik w prompcie tygodniowym** (`<slownik>` w `ReportPrompt`, statyczny, więc w cache): każdy klucz
  podsumowania z jednostką i definicją, przedziały CGM, poziomy hipoglikemii, GRI ze składowymi, TITR jako cel
  pomocniczy. Wcześniej trzy style nazw i brak jednostek zmuszały model do zgadywania (Healey 2025:
  <https://pmc.ncbi.nlm.nih.gov/articles/PMC11707017>).
- **Dane w tagach XML na górze, zadanie na końcu** w obu raportach (zalecenie Anthropic dla długich promptów z danymi).
- **Bez szumu:** `startMillis` usunięte z danych dla modelu.
- **Nazwy epizodów:** `hipo <70`, `hipo <54 (poziom 2)`, `hiper >250` zamiast „hipo ciężka” (klinicznie „ciężka” to
  poziom 3, wymagający pomocy innej osoby).

### Wspólne propozycje: stan

| # | Propozycja | Stan |
|---|------------|------|
| 1 | Słownik danych w prompcie | zrobione (oba) |
| 2 | Dane w XML na górze, zadanie na końcu | zrobione (oba) |
| 3 | Effort A/B (tydzień `medium`/`high`, miesiąc `high`/`xhigh`) | zrobione: oba raporty na `high` (patrz „Jak działa agent”) |
| 4 | Pamięć jako rejestr działań | zrobione w tygodniowym (`<poprzedni_raport>`, `actions` i `progress` w `get_previous_reports`); prompt każe najpierw ocenić bieżące dane |
| 5 | Lista „już mówiłem” | zrobione w tygodniowym (`<juz_mowilem>`) |
| 6 | Nie leczyć dobrej kontroli na siłę | zrobione (`<zmiany_ustawien>`) |
| 7 | Wykres AGP jako obraz | zrobione w tygodniowym (PNG przed tekstem pierwszej wiadomości) |
| 8 | Zapis pierwszej wiadomości do testów regresji | zrobione (`first_message`) |

---

## Raport ogólnego zdrowia (co miesiąc)

„Przegląd zdrowia”: szeroki obraz (sen, regeneracja, aktywność, ciało, ciśnienie, badania, odżywianie i suplementy)
obok raportów tygodniowych. Kod: `MonthlyHealthReportService`, prompt `health/HealthReportPrompt.java`
(+ `SupplementSafety.PROMPT_TEXT`), narzędzia `health/HealthReportTools.java`.

### Kiedy i za jaki okres

- **Kiedy:** pierwsza niedziela miesiąca o 19:00 (cron `0 0 19 1-7 * SUN`), godzinę po raporcie tygodniowym.
- **Okres:** poprzedni miesiąc kalendarzowy. Okres porównawczy to miesiąc przed nim.
- **Ręcznie:** `POST /report/monthly/send?month=YYYY-MM`, a bez parametru ostatnie 30 dni (porównanie: 30 dni
  wcześniej).

### Co trafia do prompta

**Pierwsza wiadomość** (`MonthlyHealthReportService.firstMessage`): dane w tagach wewnątrz `<dane>`, na końcu
zadanie „Przygotuj przegląd zdrowia za okres … (dziś …)”.

| Tag / część                | Zakres                                    | Postać |
|----------------------------|-------------------------------------------|--------|
| `<pacjent>`                | stałe                                     | JSON: płeć, typ, rok urodzenia, rok rozpoznania, palenie, wzrost, choroby, leki i suplementy z kafelka „Suplementy i leki” (osobne pola `leki`, `suplementy`) |
| `<terapia>`                | profil z dnia końca okresu                | wersja AAPS, profil (insulina z DIA i szczytem, procent, przesunięcie, dobowa baza, bez wierszy godzinowych) i wypełnione ustawienia `report.aaps` jako „klucz = wartość”. Tylko kontekst: miesięczny nie zmienia ustawień pompy |
| `<kontekst>`               | –                                         | raporty tygodniowe w okresie i w 12 tyg., wcześniejsze miesięczne, aktywne suplementy, niespójności, `sezonNiskiegoNaslonecznienia` |
| `<odpowiedzi>`             | 1 raport                                  | pytania poprzedniego miesięcznego z odpowiedziami `[{question, answer}]` |
| `<notatki>`                | okres raportu                             | wszystkie notatki użytkownika z okresu (Nightscout `Note`/`Exercise`/`Announcement` i `profile_note`): `czas`, `zrodlo`, `tekst`. Prompt mówi, że to jego kanał komunikacji z modelem (szukać pytań do siebie i informacji zmieniających wnioski), ale większość wpisów dodaje automatycznie AndroidAPS: te są danymi o zdarzeniach, uwaga na notatki pisane przez człowieka |
| `<badania>`                | cała historia wyników                     | ostatni wynik HbA1c, LDL, HDL, TG, eGFR, UACR, ALT, TSH i witaminy D z datą, jednostką i poprzednim wynikiem; „brak wyniku”, gdy nigdy nie wpisane |
| `<podsumowanie>`           | patrz niżej                               | JSON `HealthSummary` |

Zawartość `<podsumowanie>`:

| Część                      | Zakres                                    | Postać |
|----------------------------|-------------------------------------------|--------|
| `scorecard`                | okres                                     | 8 obszarów: status (`GOOD`/`ATTENTION`/`CONCERN`/`NO_DATA`) i jednozdaniowy nagłówek |
| `glucose`, `previousGlucose` | okres i poprzedni okres                 | agregaty (`GlucoseMetrics`: TIR, TITR, <54, 54–69, >180, >250, średnia, SD, CV, GMI, LBGI/HBGI, GRI, epizody, insulina i węglowodany na dobę, pokrycie) |
| `sleep`                    | okres (+ średnie godziny poprzedniego)    | średnie: długość, % nocy < 6 h, pora zaśnięcia i pobudki, SD pory zaśnięcia, przesunięcie weekendowe, sen głęboki/REM, czuwanie, SpO2, noce z hipo, wynik snu Samsung (`sleepScore`, poprzedni okres, liczba nocy) |
| `recovery`                 | okres; baza = mediana 180 dni; autosens z okresu (+3 dni) | tętno spoczynkowe teraz/poprzednio/baza, mediana autosens, dni ostrzegawcze, wynik energii Samsung (`energyScore` teraz/poprzednio/baza = mediana historii, liczba dni) |
| `activity`                 | okres i poprzedni                         | kroki, minuty ćwiczeń/tydzień (z dni noszenia), aktywne dni, dystans, z Samsung Health: czas aktywności na dzień (teraz/poprzednio), kalorie aktywne i wszystkie, piętra |
| `body`                     | okres; talia = ostatni pomiar w historii  | waga, zmiana, BMI, tkanka tłuszczowa, kcal i białko na dobę (tylko z posiłków z pełnym składem) |
| `bloodPressure`            | okres i poprzedni                         | średnia skurczowe/rozkurczowe (bez pierwszego dnia serii od 4 dni), kategoria ESC 2024, `protocol` = ocena serii (za mało < 3 dni / krótka < 7 / pełna) |
| `wellbeing`                | ankiety z tygodni nachodzących na okres   | liczba tygodni, średni i najniższy WHO-5, średnie stres/energia/sen/obciążenie, częste źródła stresu cukrzycowego, `indicative` |
| `checks`, `labVisit`       | cała historia wyników vs dziś             | daty i statusy (`NEVER`/`OVERDUE`/`DUE_SOON`/`OK`); wartości kluczowych badań są w `<badania>` |
| `weekly[]`                 | raporty tygodniowe z datą w okresie       | tylko `summary` każdego |
| `nutrition`                | wzorce jedzenia: 90 dni do końca okresu; suplementy i decyzje: całość; badania odżywcze: ostatni wynik; badania spoza katalogu: 24 mies. | grupy produktów (dni/tydz., udział kcal i białka, przykłady), brakujące grupy, pewność; okresy suplementów i leków; efekt suplementu (wynik przed/po, werdykt kodu); wcześniejsze zalecenia z decyzją i `blockedReason` (dawka wstrzymana przez kod); podejrzenia |
| `dataNotes[]`              | okres                                     | zdania o ograniczeniach danych |

**Narzędzia:**

| Narzędzie | Zwraca | Zakres i postać |
|-----------|--------|-----------------|
| `get_daily_data(days)` | 28 wskaźników dziennych (z `gorszyDzien` z ankiety samopoczucia): sen poprzedniej nocy, zaśnięcie, fazy snu, SpO2, wynik snu i energii (Samsung), kroki, ćwiczenia, czas aktywności, kalorie aktywne, piętra, tętno, ciśnienie, waga, TIR, średnia, CV, hipo, noc po dniu, insulina, węglowodany, kcal, białko, ostatni posiłek, autosens | 7–180 dni (domyślnie długość okresu), **jeden wiersz na dzień**. Glikemia tylko w 90 dniach i przy pokryciu CGM ≥ 50%, autosens z okresu raportu (+3 dni, co najmniej 28). Opisy pól są w opisie narzędzia. |
| `compare_days(metric, op, threshold, outcome, lag_days, days)` | dni z warunkiem vs pozostałe, ten sam lub następny dzień: średnie, różnica, 95% przedział (bootstrap), `istotne` | przy < 5 dniach w grupie tylko liczniki |
| `get_factor_effects(scope)` | czynniki dnia (wkłucie, sensor, weekend, alkohol, choroba, stres, późna kolacja, zegarek, gorszy dzień z ankiety…) vs TIR, średnia, CV, noc, na czczo | `okres` albo `historia` (90 dni) |
| `get_activity_by_hour(days)` | jak w raporcie tygodniowym: kroki i tętno wg godziny doby, dnia tygodnia i tabela dzień po dniu | domyślnie okres raportu |
| `get_weekly_reports` | pełna analiza AI raportów tygodniowych z odpowiedziami | 12 tygodni, bez liczb |
| `get_health_records` | wszystkie wyniki badań z wartościami | cała historia (kluczowe są już w `<badania>`) |
| `get_previous_monthly` | wcześniejsze raporty miesięczne: scorecard, pełna analiza AI, pytania z odpowiedziami | do 12 |
| `get_food_patterns(days)` | jak `nutrition.foodPatterns` | 30 dni albo cała historia |
| `get_supplements` | jak suplementowa część `nutrition` | powtarza pierwszą wiadomość |
| `get_notes(days)` | notatki użytkownika jak w `<notatki>` | okres raportu albo `days` wstecz (7-180; źródło sięga 90 dni) |
| `get_wellbeing(weeks)` | tygodniowe ankiety samopoczucia: WHO-5 z odpowiedziami, stres, energia, jakość snu, obciążenie cukrzycą, źródła stresu (etykiety), wydarzenia, gorsze dni, notatka | 4, 12 albo 26 tygodni do końca okresu, od najnowszej |

### Raporty z przeszłości

- **Miesięczne:** do 12 wcześniejszych (`report.monthly.previous-monthly`) ze statusem `SENT` albo `SENT_WITHOUT_AI`,
  tylko te, które kończą się przed początkiem bieżącego okresu, jeden na okres (najnowszy przebieg), od najnowszego
  okresu (`HealthDataLoader.previousMonthly`). Ręczny przebieg za 30 dni nie widzi już jako „poprzedniego” raportu za
  nakładający się miesiąc.
- **Tygodniowe:** z ostatnich 12 tygodni do końca okresu (`report.monthly.weekly-history-weeks`). W pierwszej
  wiadomości tylko `summary` tych z okresu, a przez narzędzie pełna analiza AI z odpowiedziami.

### Struktura wyjściowa i dlaczego taka

Etap 1 (`HealthAnalysis.SCHEMA`), potem etap 2 w tej samej rozmowie (`NUTRITION_REQUEST` → narzędzie
`submit_nutrition` ze schematem `NUTRITION_SCHEMA`). Dwa etapy są dlatego, że jeden schemat z oboma częściami
przekraczał limit gramatyki API („compiled grammar is too large”, 2026-12-07). Drugi etap dziedziczy thinking, wyniki
narzędzi i cache.

Etap 2 oddaje odpowiedź wywołaniem narzędzia `submit_nutrition`, a nie zmianą formatu odpowiedzi. Narzędzie jest
zdefiniowane od pierwszego zapytania, więc narzędzia i format odpowiedzi są takie same we wszystkich zapytaniach i etap 2
czyta całą rozmowę z cache. Wcześniej zmiana formatu unieważniała cache: etap 2 zapisywał od nowa ~118 tys. tokenów,
czyli ~$0,6 i ~40% kosztu raportu (przebieg 2026-12-08). Bez gramatyki dane narzędzia sprawdza
`AgentLoop.problems` (wymagane pola, enumy, typy); błąd wraca do modelu jako błąd narzędzia do poprawienia. Tekst
zamiast narzędzia daje ponowną prośbę, a wywołanie przed odpowiedzią główną jest odrzucane.

| Pole | Co zawiera | Dlaczego |
|------|------------|----------|
| `summary` | 4–7 zdań: sukces → ryzyko → jedna rzecz | czytelnik w 30 s wie, co ważne; kolejność wzięta z przeglądu WHOOP, Oura, Glooko i ADA |
| `areaComments[]` | dla każdego z 8 obszarów `comment` (liczby na tle historii) i `advice` (konkretne zalecenia z liczbami pacjenta) | kod podaje status i liczby, a model dopisuje „co to znaczy i co zrobić”; kod nie ma gotowych porad |
| `progress[]` | temat, było, jest, werdykt | rozliczalność działań |
| `connections[]` | 2–5 powiązań między obszarami z dowodem i siłą | największa wartość przeglądu całościowego; tylko z `compare_days`/`get_factor_effects`, żeby nie zmyślał korelacji |
| `lessons[]` | 1–2 „lekcje miesiąca”: mechanizm, badania, dane pacjenta, wskazówki | edukacja; temat nie może się powtarzać |
| `actions[]` | najwyżej 3 mierzalne działania | mało, żeby dało się je wykonać, i mierzalne, żeby następny raport mógł je rozliczyć |
| `weeklyConsistency` | jak miesiąc ma się do raportów tygodniowych | spójność |
| `doctorTopics[]`, `questionsForUser[]`, `dataGaps[]` | tematy do lekarza, ≤ 3 pytania, braki danych i jak je uzupełnić | bezpieczeństwo bez diagnoz; pytania wracają z odpowiedziami w następnym raporcie |
| `nutrition` | `overview`, `dietGaps`, `foodFirst`, `testsToDo`, `otherTests`, `supplementation[]`, `tips`, `mealPlan` | kolejność: luka → najpierw jedzenie → badanie → suplement tylko po potwierdzeniu. Każda pozycja suplementu ma 4 uzasadnienia (`whyImportant`, `evidence`, `whyThisProduct`, `whyThisDosing`) i stopień dowodów A/B/C, żeby decyzja była przejrzysta. `nutrient`, `status` i `amountUnit` są enumami, bo `SupplementValidator` sprawdza po nich dawki względem UL (EFSA) i blokuje żelazo bez ferrytyny oraz potas. |
| `nutrition.mealPlan` | `intro`, 3 dni × posiłki (`meal`: enum śniadanie…kolacja, `dish`, `ingredients` na 1 porcję, `steps` 3-6, `minutes`, `carbsG` – szacunek co 5 g, `why`) | przykładowy jadłospis, który pokazuje zalecenia w praktyce: pokrywa `dietGaps` i `foodFirst`, uwzględnia zdrowie (sól i potas przy nadciśnieniu, cukry proste i błonnik przy stłuszczeniu wątroby, tłuszcze przy lipidach z `<badania>`, IG i białko przy cukrzycy, interakcje z lekami). Kuchnia polska, szybkie przepisy (do ~20 min pracy), warzywa i owoce sezonowe z `<kontekst>` (`miesiacRaportu`, `poraRoku`). Mail pokazuje go pod „Możliwe luki w diecie”, tabelą na dzień, z dopiskiem, że węglowodany to szacunek. |

Kolejność w mailu: podsumowanie → tabela obszarów (status z kodu + komentarz i zalecenia AI) → „Co zrobić w tym
miesiącu” → postępy → powiązania → lekcja → odżywianie i suplementacja → tabele z liczbami → raporty tygodniowe →
tematy do lekarza, pytania, braki danych → ograniczenia danych → koszt.

### Czy model rozumie dane (analiza i stan)

Raport za listopad 2026 pytał, skąd pochodziły dane z zegarka „w poprzednim raporcie”, i czy pacjent bierze leki na
nadciśnienie. Przyczyny i stan po 8.12:

| # | Problem | Stan |
|---|---------|------|
| 1 | „Poprzedni” raport miesięczny bywał z późniejszego, nakładającego się okresu (sortowanie po dacie utworzenia) | poprawione: filtr po okresie, jeden na okres |
| 2 | Statusy `GOOD`/`ATTENTION`/`CONCERN`/`NO_DATA` bez mapy na 🟢🟡🔴⚪ | poprawione: legenda w prompcie |
| 3 | Brak leków jako faktu o pacjencie | poprawione: leki przyjmowane teraz z kafelka „Suplementy i leki” w `<pacjent>`; gdy nic nie wpisano, prompt mówi, że to nie znaczy „nie bierze” |
| 4 | Brak kontekstu terapii | poprawione: `<terapia>` (insulina, DIA, Dynamic ISF, ustawienia AAPS) |
| 5 | Prompt kazał oceniać samopoczucie „z notatek”, których model nie dostaje | poprawione: z odpowiedzi i czynników stres/choroba |
| 6 | Wartości badań tylko przez `get_health_records` | poprawione: `<badania>` z ostatnim i poprzednim wynikiem |
| 7 | Pola bez wyjaśnienia (`spo2Min`, `weekendWakeShift`, `hypoNights`, `exerciseMinPerWeek`, zaniżone `kcalPerDay`) | poprawione: słownik pól i progi statusów każdego obszaru w prompcie |
| 8 | Dawka zablokowana przez `SupplementValidator` zostaje w `analysis_json` i wraca w `pastRecommendations` | poprawione: przed zapisem pozycja dostaje `blocked` i `blockedReason`; następne raporty nie traktują jej jako zalecenia, a strona WWW pokazuje powód zamiast dawki |
| 9 | Autosens tylko z 28 dni przed końcem okresu | poprawione: stany pętli z całego okresu + 3 dni |
| 10 | Zbędne spacje w linii „Suplementy i leki” | znikło razem ze starym układem wiadomości |

Zasady dodane do promptu: ciśnienie domowe według protokołu ESC 2024 (2 pomiary rano i wieczorem przez 7 dni; przy
mniejszej liczbie pomiarów ostrożnie i z propozycją takiego tygodnia), dane z zegarka jako trend względem własnej
bazy, a dni bez danych z zegarka to brak noszenia lub synchronizacji.

Ciśnienie liczone przez kod według protokołu ESC na średnich dziennych (kilka wpisów z formularza z jednego dnia
jest uśrednianych; zegarek daje jedną średnią dzienną): pierwszy dzień serii od 4 dni jest pomijany, mniej niż 3 dni daje wynik orientacyjny (najwyżej
🟡, nigdy 🔴), a `protocol` mówi, jak seria ma się do 7 dni zalecanych przez ESC.

Od 22.12.2026 każdy wpis ciśnienia dostaje porę dnia (z chwili zapisu, strefa Europe/Warsaw; sama godzina nie jest
przechowywana). Raporty dostają porę dnia (rano 5–11, dzień 11–17, wieczór 17–22, noc 22–5): miesięczny w `bloodPressure.measurements` /
`partsOfDay` (także tabele w mailu) i w `get_health_records`, tygodniowy w `bloodPressureReadings` oceny ryzyka
(ostatnie 28 dni). Wpis z datą wsteczną też dostaje porę dnia z chwili zapisu.

### Propozycje ulepszeń (miesiąc): co zostało

1. ~~Pomiary ciśnienia rano i wieczorem osobno~~ – zrobione 22.12.2026 (pora dnia przy każdym wpisie).

---

## Raport cukrzycowy (co tydzień)

Kod: `WeeklyReportService`, prompt `agent/ReportPrompt.java`, narzędzia `agent/ReportTools.java`, liczby
`metrics/ReportAnalyzer.java` → `ReportAnalysis.summary()`.

### Kiedy i za jaki okres

- **Kiedy:** niedziela 18:00 Europe/Warsaw. Ręcznie: `POST /report/weekly/send`.
- **Okres:** 7 dni przed uruchomieniem. Jedna data może mieć tylko jeden wysłany raport.

### Co trafia do prompta

**Pierwsza wiadomość** (`WeeklyReportService.firstMessage`). Najpierw obraz: wykres profilu dobowego tygodnia (PNG,
ok. 1–2 tys. tokenów). Potem dane w tagach wewnątrz `<dane>`, na końcu zadanie. Na danych z 8.12 samo podsumowanie
ma ok. 31 tys. znaków.

1. `<pacjent>`: JSON, patrz „Oba raporty”.
2. `<aaps>`: wersja AAPS, link do repozytorium w tej wersji, linki raw do kluczowych plików, dokumentacja, i
   `ustawienia`: każdy klucz katalogu `AapsSettings.CATALOG` z polskim znaczeniem, jednostką, nazwą preferencji w AAPS
   (`kluczAaps`), wartością domyślną AAPS 4.0.0 i wartością użytkownika albo „nie podano”; oraz `automatyzacje`:
   automatyzacje AAPS włączone teraz z kafelka „Automatyzacje” (`PatientAutomations`: nazwa – reguła, od kiedy;
   nic nie wpisano = „brak wpisanych…”, co nie znaczy, że ich nie ma). AAPS nie wysyła automatyzacji do Nightscout,
   więc wpisuje je użytkownik. Raport miesięczny podaje je w `<terapia>`, w polu `automatyzacje`.
   Po nim `<kalkulator>`: publiczne repozytorium kalkulatora i linki raw do plików z regułami bolusa i WW/WBT   (`CalculatorSources`); raport miesięczny dostaje to samo w `<terapia>.kodKalkulatora`.
3. `<poprzedni_raport>`: rejestr działań ostatniego raportu `SENT` (data, `actions`, `progress`,
   `settingsRecommendations`).
4. `<odpowiedzi>`: pytania ostatniego raportu z odpowiedziami.
5. `<juz_mowilem>`: wskazówki z 2 ostatnich raportów.
6. `<raport_miesieczny>`: skrót ostatniego raportu miesięcznego.
7. `<samopoczucie>`: ankieta samopoczucia tygodnia raportu (albo ostatnia z 14 dni z `uwaga`, albo „nie wypełniono”)
   z etykietami i 3 poprzednimi tygodniami do porównania (`WellbeingSection`).
8. `<podsumowanie>`: liczby policzone przez kod (`ReportAnalysis.summary()`):

| Klucz | Zakres | Postać |
|-------|--------|--------|
| `tydzien`, `poprzedniTydzien` | 7 dni, 7 dni przed | agregaty `GlucoseMetrics` |
| `trend4Tygodnie` | 4 kolejne tygodnie | TIR, średnia, CV, GMI, TBR na tydzień |
| `historia` | 90 dni | agregaty |
| `dni` | 7 dni | **wiersz na dzień**: pokrycie, średnia, TIR, <70, >180, CV, min, max, węglowodany, insulina, liczba hipo |
| `zdarzeniaHipoHiper` | 7 dni | lista epizodów ≥ 15 min: typ (`hipo <70`, `hipo <54 (poziom 2)`, `hiper >250`), start, czas, wartość skrajna |
| `profil` | dzień końca okresu | nazwa, procent, przesunięcie, insulina (nazwa, DIA, szczyt, stężenie), DIA, dobowa baza |
| `ustawieniaGodzinowo` | profil: dzień końca okresu; sygnały: 28 dni; glikemia: 28 dni | **24 wiersze**: baza, IC, ISF, cel dolny i górny z profilu; godziny na czczo, podana/planowana, dryf, podpowiedź bazy; bloki posiłków, efektywne/zalogowane, podpowiedź IC; dni z CGM, P10/mediana/P90, % < 70 i > 180, podpowiedź celu; autosens i ISF pętli/profilu z tej godziny |
| `glikemiaGodzinowoTydzien` | 7 dni | 24 godziny × percentyle (to samo co na wykresie) |
| `zmianyProfilu` | 14 dni | lista przełączeń profilu |
| `sygnalyUstawien` | 28 dni | sygnały w przedziałach 1-godzinnych (sąsiednie godziny o tym samym kierunku złączone, np. `08:00-10:00`): baza, IC, cel; ISF tylko bez Dynamic ISF (z nim jeden wpis „nie dotyczy (Dynamic ISF)”) |
| `stanPetli` | 28 dni | autosens (mediana, P10–P90, % oporności/wrażliwości), ISF pętli/profilu, Dynamic ISF od kiedy, IOB (mediana, P10–P90), IOB z bazy (mediana, % ujemnych), aktywność insuliny U/h, COB (mediana przy posiłku, % czasu), Dev (wszystkie i na czczo), % czasu w każdym statusie pętli, sygnały |
| `zjawiskoBrzasku` | 28 dni | mediana wzrostu 3→7, liczba nocy |
| `podejrzaneProdukty` | 90 dni, produkty z ≥ 3 posiłków | do 10 z werdyktem innym niż „zgodne” |
| `posilkiWgPory`, `posilkiWgWBT`, `posilkiWgPreBolusa`, `podjadanie` | 90 dni | mediany wzrostu (0–3 h i 3–6 h), stosunek węglowodanów, % hiper/hipo w grupie |
| `wbtDoAaps` | 28 dni przed `wbt-ecarbs.since` i od niego; dopasowanie: 28 dni | reguły eCarbs (klucze `wbt-ecarbs.*`), sygnał kodu, propozycja jako klucze application.yml, uzasadnienie, `dopasowanie` (liczba bloków posiłków, korekta IC, pewność) |
| `istotneCzynniki` | 90 dni | do 15 istotnych efektów czynników dnia |
| `zegarek` | tydzień, poprzedni, 28 dni | średnie |
| `ryzyko` | CGM 14 dni + badania (cała historia) | jakościowe ryzyko powikłań, najnowsze wyniki z terminami, zaległe, brakujące, aktualne, wizyta w laboratorium, GMI vs HbA1c, GRI, niespełnione cele konsensusu |
| `kompletnoscDanych` | tydzień | pokrycie CGM, dni bez posiłków, posiłki bez składu, niewyjaśnione wzrosty, brakujące wkłucia, dni z zegarka |
| `notatkiTygodnia` | 7 dni | tekst notatek ze źródłem; prompt opisuje je jako kanał komunikacji użytkownika z modelem (pytania do modelu, informacje zmieniające wnioski); większość wpisów to automatyczne komunikaty AndroidAPS |

**Narzędzia** (`period`: `tydzien` = 7 dni, `4tygodnie` = 28, `historia` = do 90):

| Narzędzie | Zwraca | Postać |
|-----------|--------|--------|
| `get_day_details(date)` | jeden dzień | **24 wiersze godzinowe**: średnia, min, max glikemii, bolus, SMB, baza podana i planowana, z pętli: średnie IOB, IOB z bazy, COB, aktywność insuliny, suma Dev i status pętli, gdy nie była zamknięta (tylko w `report.loop-days`), kroki, tętno (średnie, max) i minuty aktywności (`aktywneMin`) z zegarka (gdy telefon przesłał dane godzinowe; kroki pomijane w dniu z krokami rozłożonymi równo, jest wtedy `krokiGodzinowe: niedostępne`); posiłki z wynikami; zdarzenia; cele tymczasowe, zmiany wkłucia i profilu, notatki |
| `get_hourly_pattern(period)` | profil dobowy | 24 godziny × percentyle 5/25/50/75/95 |
| `get_meal_outcomes(period, window, only_problems)` | posiłki | do 60 ostatnich: start, IOB i COB pętli tuż przed posiłkiem, wzrost do szczytu i czas, późny wzrost, min, glikemia po 4 h, hipo/hiper w 5 h, bolus, insulina pętli ponad plan, pre-bolus, węglowodany efektywne/zalogowane, skład |
| `get_food_impact(food)` | ranking produktów albo wszystkie posiłki z jednym produktem | 90 dni |
| `get_meal_timing_analysis` | grupy: pora dnia, 2-godzinne przedziały, WBT, wielkość, kcal, IG, pre-bolus, podjadanie, źródło; `leczenieHipo`: jedzenie przy glikemii < 70 (od 30 min przed do 10 min po starcie), poza wszystkimi statystykami posiłków | z legendą `uwaga` |
| `get_wbt_calibration` | posiłki z WBT przed i po zmianie reguł wg WBT (hipo w 6 h, COB przy hipo, najwyższe COB, wzrost 0–3 h i 3–6 h, insulina pętli, hiper); `fit`: parametry factor/per-wbt/low-carb/max-factor (obecna, dopasowana, proponowana wartość) i `bands` (potrzebna część WBT vs obecny model wg WBT i węglowodanów bloku) | 28 dni |
| `get_bolus_calibration` | dawka do posiłku z kalkulatora (`meal_bolus`): wzór z kluczami `meal-bolus.*`, liczba dawek, wg pory dnia: część dawki, posiłki, hipo w 5 h, mediana wzrostu 0–3 h, efektywne/wpisane węglowodany, sygnał i propozycja; waga IOB (posiłki z wolnym IOB > 1 U i bez); ruch: posiłki ze zmniejszoną dawką za kroki vs bez (hipo w 5 h, wzrost), propozycje `meal-bolus.activity-factor-*`, `steps-low`; ostatnie 20 posiłków z dawką, jej rozpisaniem, podanym bolusem i wynikiem | 28 dni |
| `get_factor_analysis(factor)` | wszystkie porównania czynników albo jeden czynnik z wartościami dni | 90 dni |
| `get_glucose_events(type, period)` | epizody z kontekstem: insulina 3 h przed, posiłki 5 h przed, inne zdarzenia 3 h przed, stan pętli (IOB, IOB z bazy, COB, aktywność, Dev) na starcie, 1 h i 2 h przed, ostatnie eventualBG i insulinReq, statusy inne niż zamknięta pętla 3 h przed | do 60 |
| `get_settings_signals(area)` | `area`: baza, IC, ISF, cel; okres, Dynamic ISF, profil z 24 godzinami, wiersze godzinowe, sygnały, baza na czczo bez wygładzania, brzask, uwaga o wygładzaniu i opóźnieniu bazy | 28 dni |
| `get_loop_state` | pełna analiza pętli: 24 bloki 1-godzinne (autosens, ISF pętli, IOB, aktywność, COB, Dev; IOB z bazy i Dev z przebiegów na czczo), ostatnie 14 dni dzień po dniu (też IOB, IOB z bazy, % czasu z COB, sumy dodatnich i ujemnych Dev, % zamkniętej pętli) | 28 dni |
| `get_wearable_data(period)` | zegarek dzień po dniu z glikemią dnia i nocy (też `wynikSnu`, `wynikEnergii`, `czasAktywnosciMin`, `kalorieSpalone`, `kalorieAktywne`, `pietra`); tabela „Zegarek” w mailu ma wiersze wyniku snu/energii i czasu aktywności/kcal/pięter; czynniki dnia: „wynik snu (Samsung)” i „wynik energii (Samsung)” niski = dolne 25% własnej historii | wiersz na dzień |
| `get_activity_by_hour(period)` | kroki i tętno wg godziny doby (średnio na dzień; godzina bez wpisu = 0 kroków) i wg dnia tygodnia: kroki dziennie, tętno, podział noc/rano/popołudnie/wieczór, 3 najaktywniejsze godziny (`ActivityByHour`); `najwyzszeTetnoGodziny` (top 3 wg tętna) i `dniGodzinowo` (dzień po dniu: 24 wartości tętna, kroków i minut aktywności po przecinku, `—` = brak); `aktywneMinutySrednio` / `poryDnia.aktywneMinuty`: czas aktywności z Samsung Health (pole `activeMinutes`, telefon czyta je przez Samsung Health Data SDK), średnio na dzień, który go ma. **Dzień, w którym wszystkie godziny mają tyle samo kroków** (suma dzienna rozłożona równo przez Health Connect, `ActivityByHour.flatSteps`: ≥ 12 godzin, jedna wartość), nie wchodzi do kroków godzinowych, pór dnia ani najaktywniejszych godzin (nadal liczy się w `krokiDziennie`); `dniZRozklademKrokowWGodzinach` mówi, ile dni ma prawdziwy rozkład, a przy 0 prompt ma oceniać porę ruchu z tętna | tylko dni z danymi godzinowymi |
| `get_risk_details` | jak `ryzyko` | – |
| `get_notes(period)` | notatki | lista |
| `get_previous_reports(count)` | patrz niżej | – |

### Raporty z przeszłości

- **Tygodniowe:** do 8 raportów `SENT`/`SENT_WITHOUT_AI`, jeden na datę (najnowszy przebieg), wybrane z 16 ostatnio
  utworzonych (`WeeklyReportService.history`). Z ostatniego `SENT` rejestr działań idzie od razu do
  `<poprzedni_raport>`, z 2 ostatnich wskazówki do `<juz_mowilem>`, resztę daje `get_previous_reports`.
- **Miesięczny:** ostatni `SENT`: `summary`, `actions`, tytuły `lessons`, `doctorTopics`.

### Struktura wyjściowa i dlaczego taka

`AiAnalysis` (structured output, wszystkie pola wymagane):

| Pole | Co | Dlaczego |
|------|----|----------|
| `summary` | 3–6 zdań: co dobrze → największe ryzyko → jedna rzecz | szybki obraz tygodnia; dobre rzeczy najpierw motywują |
| `actions[]` | ≤ 3 działania „jeśli/kiedy X, to Y” z uzasadnieniem | wybór najważniejszego ze wszystkich wniosków; mierzalne, żeby rozliczyć w `progress` |
| `progress[]` | temat, było (z datą raportu), jest, werdykt (enum) | rozliczalność i nie powtarzanie nieskutecznych rad |
| `observations[]` | ważne obserwacje | szczegóły dla chętnych |
| `settingsRecommendations[]` | obszar (baza, IC, cel; ISF tylko bez Dynamic ISF; albo ustawienie AAPS), pora jako przedział 1-godzinny `HH:00-HH:00`, sugestia „obecna → nowa wartość”, uzasadnienie, pewność | oddzielone od działań, z pewnością, bo dotyczą bezpieczeństwa; przedziały 1-godzinne, bo tak ustawia się profil w AAPS |
| `mealFindings[]`, `timingFindings[]`, `factorFindings[]` | posiłki i produkty, pora jedzenia, czynniki | szczegóły w osobnych sekcjach maila |
| `riskAssessment[]` | ryzyko jakościowe per obszar | bez procentów i bez diagnoz |
| `dietTips[]`, `lifestyleTips[]` | wskazówki | konkretne, z produktami, które pacjent je |
| `dataGaps[]` | brak, dlaczego ważny, jak uzupełnić | poprawia następne raporty |
| `questionsForUser[]` | ≤ 3 pytania | odpowiedzi wracają w następnym raporcie |
| `checksToRecord[]` | pełna lista badań (enum kodów katalogu) z powodem | steruje formularzem „Wyniki badań” i planem wizyty w laboratorium |

Mail: podsumowanie → „Co zrobić w tym tygodniu” → postępy → kafelki z liczbami → profil dobowy → trend 4 tygodni → dni
→ ustawienia (ze stanem pętli) → posiłki i produkty → pora jedzenia → czynniki → zegarek → ryzyko i badania → braki
danych → wskazówki → obserwacje → pytania → zastrzeżenie i koszt.

Od 21.12.2026 mail pokazuje mniej surowych tabel, a więcej wniosków (dane dla modelu się nie zmieniły):
- „Ustawienia”: bez tabeli „Sygnały z danych (ostatnie 28 dni)”. Sygnały kodu dostaje tylko model
  (`sygnalyUstawien`, `get_settings_signals`), a w mailu są jego `settingsRecommendations` i `weeklyChange`.
- „Posiłki i produkty”: tylko `mealFindings` modelu (najwyżej 3 wnioski, synteza z liczbą posiłków). Bez tabel
  „Produkty jedzone co najmniej 3 razy” i „Posiłki tygodnia z problemem”; model ma je w `get_food_impact` i
  `get_meals`.
- „Pora i sposób jedzenia”: jedna tabela grup z nagłówkami (pora dnia, bolus względem jedzenia, WBT, podjadanie) i
  objaśnieniem kolumn.
- „WBT do AAPS” i „Dawka do posiłku z kalkulatora”: najpierw werdykt (sugestia słowami i w procentach, klucz
  `application.yml` pod spodem), potem tabela. WBT: jeden wiersz na grupę „przed → po” z kolorem (zielone = lepiej)
  i oceną „lepiej / gorzej / mieszany”. Dopasowanie reguł (EcarbsModelFitter) widać dopiero od `minMeals` bloków
  posiłków; wcześniej jedna linia „za mało”, bo wartość dopasowana z kilku bloków to szum (stąd wcześniejsze
  sprzeczne „Obecnie 0.4, Dopasowane 0.475, Propozycja → 0.3”: propozycja szła z reguły hipo przy wysokim COB,
  a nie z dopasowania). Wzory i reguły są małym przypisem.
- „Sygnały przekąsek z zegarka” (od 21.12.2026, tylko gdy były sygnały; `SnackSignalAnalyzer`, AD-24): werdykt
  (propozycja zmiany gramów o 5 g albo „Bez zmian w gramach sygnałów”), potem liczba sygnałów wg gramów, hipo < 70
  w 4 h po sygnale, liczba bloków z przewagą sygnałów i mediana efektywne/wpisane. Agent dostaje to samo w
  podsumowaniu jako `sygnalyPrzekasekZZegarka`. Gramy są stałe w aplikacji zegarka, więc zmiana wymaga jej
  przebudowania. Od 10 bloków z przewagą sygnałów raport proponuje też `snack-signal.eaten-share` (AD-26): część
  podanych gramów, dla której dawka po sygnale ma być bezpieczna (20. percentyl efektywne/wpisane, 0,3–0,8).

### Zmiany ustawień AAPS w przedziałach 1-godzinnych

Profil AAPS ma bazę, IC, ISF i cel ustawiane co godzinę, więc raport też liczy i sugeruje je co godzinę
(`SettingsSignalsCalculator`, 28 dni):

- **Wygładzanie:** podpowiedź dla godziny h łączy próbki z godzin h−1, h, h+1. Pojedyncza godzina z 28 dni ma za mało
  próbek na czczo; okno 3 h daje ich 3× więcej, a nadal pozwala wskazać konkretną godzinę. Wiersze godzinowe pokazują
  też glikemię i pętlę samej godziny h.
- **Baza:** godziny na czczo (bez węglowodanów i bolusów przez 4 h, bez celu tymczasowego aktywności lub hipo), podana/planowana insulina
  (baza tymczasowa + SMB) i dryf glikemii. Mediana > 115% planu albo > 105% przy dryfie > +10 mg/dl/h → zwiększyć;
  < 85% albo < 95% przy dryfie < −10 → zmniejszyć. Zmiana najwyżej 20%. Prompt przypomina, że baza działa z opóźnieniem ok. 1 h (szczyt
  insuliny), więc wzorzec o godzinie h zmienia się od h−1.
- **IC:** bloki posiłków (do 3 posiłków) zaczynające się w danej godzinie: efektywne/zalogowane węglowodany.
- **Cel:** % < 70 ≥ 4% → podnieść o 10 mg/dl; % < 70 < 1%, % > 180 > 25% i mediana > środek celu + 30 → obniżyć o
  10 mg/dl, ale nie poniżej 80. Przy Dynamic ISF cel wpływa też na siłę korekt.
- **ISF:** przy włączonym Dynamic ISF (`ApsUseDynamicSensitivity`, wykrywane z `devicestatus`) ISF profilu jest tylko
  awaryjny, więc kod nie liczy sygnału ISF, a prompt każe zmieniać siłę korekt współczynnikiem
  `ApsDynIsfAdjustmentFactor`, procentem profilu albo celem.
- **Scalanie:** sąsiednie godziny o tym samym kierunku łączą się w jeden przedział (zmiana = mediana godzin, pewność =
  najsłabsza godzina, szczegóły per godzina).
- **7 dni a 28 dni:** prompt mówi, że 7 dni to mniej niż standard konsensusu (14 dni,
  <https://pmc.ncbi.nlm.nih.gov/articles/PMC9354515>), więc zmiany ustawień opierają się na sygnałach z 28 dni.

**Czy ta agregacja wystarcza?** Poprzednia nie wystarczała: baza w blokach 3-godzinnych, IC w porach dnia, ISF z całej
doby i względem ISF profilu, którego Dynamic ISF nie używa, brak analizy celu, pętla w blokach 3 h. Obecna daje
sygnał dla każdej godziny profilu z liczbą próbek i pewnością. Ograniczenie: historia Nightscout od 28.11, więc do
końca grudnia wiele godzin ma „brak danych” albo niską pewność (np. 8.12 baza 13:00–24:00 bez godzin na czczo).

### Sekcja `report.aaps` i profil

**Skąd było pytanie o insulinę i DIA (raport z 7.12).** Konfiguracja miała wtedy tylko `insulin: Fiasp`, a profil
`dostrojony` w magazynie profili Nightscout nie ma pola `dia`. Teraz:

- **Insulina i DIA z Nightscout:** AAPS 4 zapisuje w każdym `Profile Switch` pole `icfg` (nazwa, czas działania,
  szczyt, stężenie) i pełny profil `profileJson`. `ProfileTimeline` czyta oba i uwzględnia procent i `timeshift`
  (wartość o godzinie t = profil o t − przesunięcie, jak `getShiftedTimeSecs` w AAPS). Na żywo 8.12: „Fiasp 55m 7h
  U100”, DIA 7 h, szczyt 55 min. Wpis insuliny w `report.aaps` nie jest już potrzebny.
- **Cały profil na dobę** zamiast jednej chwili: `profil` + 24 wiersze w `ustawieniaGodzinowo`.
- **Katalog `report.aaps`** (`AapsSettings.CATALOG`): klucze to nazwy preferencji z kodu AAPS 4.0.0
  (`core/keys/.../DoubleKey.kt`, `IntKey.kt`, `BooleanKey.kt`), np. `ApsMaxBasal`, `ApsDynIsfAdjustmentFactor`,
  `ApsUseSmbWithCob`, oraz kilka kluczy opisowych (`aps-plugin`, `pump`, `bg-source`, `bg-smoothing`, `temp-targets`).
  Automatyzacji nie ma już w katalogu: od 14.12.2026 pochodzą z kafelka „Automatyzacje” (tabela `automation`). Model dostaje przy każdym kluczu znaczenie, jednostkę, domyślną wartość AAPS i wartość albo „nie
  podano”, więc nie musi zgadywać. Klucze dopasowywane bez względu na wielkość liter; klucze spoza katalogu idą bez
  opisu.
- Wszystkie klucze katalogu są wypełnione (8.12). Gdy w AAPS zmienisz ustawienie, zmień je też w `report.aaps`, bo
  raport nie odczyta go z Nightscout.

### Propozycje ulepszeń (tydzień): stan

| # | Propozycja | Stan |
|---|------------|------|
| 1 | Rejestr działań w pierwszej wiadomości, `actions` i `progress` w `get_previous_reports` | zrobione |
| 2 | `report.aaps` jako opisany blok | zrobione (katalog z kluczami AAPS) |
| 3 | Cały profil zamiast jednej chwili | zrobione (z `Profile Switch`) |
| 4 | Akapit o Dynamic ISF | zrobione; sygnał ISF przy Dynamic ISF = „nie dotyczy” |
| 5 | „hipo ciężka” → „hipo <54 (poziom 2)” | zrobione (dane i maile) |
| 6 | Ostrzeżenie o 7 dniach vs 28 | zrobione w prompcie |
| 7 | GRI ze składowymi | zrobione (`griHypo`, `griHyper`) |
| 8 | Kolejność przeglądu jak AGP | zrobione (`<jak_pracujesz>`) |
| 9 | Mniej szumu, profil godzinowy w pierwszej wiadomości | zrobione (`startMillis` usunięte, `glikemiaGodzinowoTydzien`) |
| 10 | Jeden raport na datę w historii | zrobione |
| 11 | Pola bez opisu (`blockLead`, `insulinLoopExtra`…) | zrobione: słownik opisuje też pola posiłków, produktów i ryzyka z narzędzi |
