@echo off
rem Live benchmark of the AI food lookup ("Dodaj posilek") models on foods from the Nightscout food DB (read only).
rem Calls the paid AI APIs: every enabled model in ai.models (application.yml) gets every food REPEATS times.
rem
rem Usage:   script\benchmark\run_food_lookup_benchmark.cmd [foods] [repeats]
rem   foods      how many foods to test (a deterministic sample of the DB, half in grams), default 100
rem   repeats    calls per food per model, default 2
rem
rem Needs: NS_LIVE_URL (the Nightscout URL; read only), ANTHROPIC_API_KEY and GEMINI_API_KEY in the environment.
rem Models: this script enables the candidates (Haiku, G3.1 Lite on top of the defaults); change them with the same
rem variables as production (AI_*_ENABLED) before running. Set BENCHMARK_YES=1 to skip the confirmation.
rem
rem Output: docs\benchmark-reports\<yyyy-mm-dd_hhmm>_food-lookup.md (+ .csv with every call).

setlocal
set "SCRIPT_DIR=%~dp0"
for %%I in ("%SCRIPT_DIR%..\..") do set "PROJECT_DIR=%%~fI"

set "FOODS=%~1"
if "%FOODS%"=="" set "FOODS=100"
set "REPEATS=%~2"
if "%REPEATS%"=="" set "REPEATS=2"

if not defined NS_LIVE_URL (echo NS_LIVE_URL is not set. & exit /b 1)
if not defined ANTHROPIC_API_KEY echo WARNING: ANTHROPIC_API_KEY is not set - enabled Claude models will fail.
if not defined GEMINI_API_KEY echo WARNING: GEMINI_API_KEY is not set - enabled Gemini models will fail.
if not defined AI_HAIKU_ENABLED set "AI_HAIKU_ENABLED=true"
if not defined AI_GEMINI_31_LITE_ENABLED set "AI_GEMINI_31_LITE_ENABLED=true"

for /f "usebackq delims=" %%T in (`powershell -NoProfile -Command "Get-Date -Format 'yyyy-MM-dd_HHmm'"`) do set "STAMP=%%T"
set "OUT=%PROJECT_DIR%\docs\benchmark-reports\%STAMP%_food-lookup.csv"
set "REPORT=%PROJECT_DIR%\docs\benchmark-reports\%STAMP%_food-lookup.md"

echo.
echo Foods:   %FOODS% from the food DB at %NS_LIVE_URL%, %REPEATS% call(s) per food per model
echo Models:  enabled models of ai.models (Haiku=%AI_HAIKU_ENABLED%, G3.1 Lite=%AI_GEMINI_31_LITE_ENABLED%, others as configured)
echo Output:  %REPORT%
echo This calls the paid AI APIs.
if not "%BENCHMARK_YES%"=="1" (
    set /p "OK=Run? [y/N]: "
    if /i not "%OK%"=="y" exit /b 1
)

set "FOOD_LOOKUP_BENCHMARK_NS=%NS_LIVE_URL%"
set "FOOD_LOOKUP_BENCHMARK_FOODS=%FOODS%"
set "FOOD_LOOKUP_BENCHMARK_REPEATS=%REPEATS%"
set "FOOD_LOOKUP_BENCHMARK_OUT=%OUT%"
set "FOOD_LOOKUP_BENCHMARK_REPORT=%REPORT%"
cd /d "%PROJECT_DIR%"
call .\gradlew.bat "-Dorg.gradle.java.home=%USERPROFILE%\.jdks\corretto-17.0.13" test --tests "*FoodLookupBenchmarkTest" -i --rerun-tasks
exit /b %ERRORLEVEL%
