@echo off
rem Live benchmark of the meal photo models (Claude + Gemini) on photos with known carbs/kcal.
rem Calls the paid AI APIs: every enabled model in ai.models (application.yml) gets every meal REPEATS times.
rem
rem Usage:   script\benchmark\run_photo_benchmark.cmd [meals] [repeats] [photo_dir]
rem   meals      how many meals to test: the first N rows of labels.csv, default 40
rem   repeats    calls per meal per model, default 3
rem   photo_dir  folder with the photos and labels.csv (file,carbs_g,kcal,...; optional last column user_input =
rem              the user's description sent with the photo, empty = none, in quotes if it contains a comma)
rem              default: script\benchmark\test_meals_data_input (all Nutrition5k meals; nutrition5k_download.py
rem              fills it).
rem
rem The script asks for the test name (default nutrition5k); it goes into the report title and file name.
rem Set BENCHMARK_NAME=<name> to skip that question.
rem
rem Models: switch them with the same variables as production before running, e.g.
rem   set AI_OPUS_ENABLED=true
rem   set AI_GEMINI_37_FLASH_ENABLED=false
rem Keys: ANTHROPIC_API_KEY and GEMINI_API_KEY from the environment.
rem Set BENCHMARK_YES=1 to skip the confirmation.
rem
rem Output: docs\benchmark-reports\<yyyy-mm-dd_hhmm>_<test name>.md (+ .csv with every call),
rem         raw run files in %LOCALAPPDATA%\photo-benchmark\runs\<yyyy-mm-dd_hhmm>\

setlocal
set "SCRIPT_DIR=%~dp0"
for %%I in ("%SCRIPT_DIR%..\..") do set "PROJECT_DIR=%%~fI"

set "MEALS=%~1"
if "%MEALS%"=="" set "MEALS=40"
set "REPEATS=%~2"
if "%REPEATS%"=="" set "REPEATS=3"
set "PHOTO_DIR=%~3"
set "DEFAULT_DIR=%SCRIPT_DIR%test_meals_data_input"
for %%I in ("%DEFAULT_DIR%") do set "DEFAULT_DIR=%%~fI"
if "%PHOTO_DIR%"=="" set "PHOTO_DIR=%DEFAULT_DIR%"
for %%I in ("%PHOTO_DIR%") do set "PHOTO_DIR=%%~fI"

where python >nul 2>nul || (echo Python 3 is required. & exit /b 1)
if not defined ANTHROPIC_API_KEY echo WARNING: ANTHROPIC_API_KEY is not set - enabled Claude models will fail.
if not defined GEMINI_API_KEY echo WARNING: GEMINI_API_KEY is not set - enabled Gemini models will fail.

if not exist "%PHOTO_DIR%\labels.csv" (
    if /i not "%PHOTO_DIR%"=="%DEFAULT_DIR%" (
        echo No labels.csv in %PHOTO_DIR%
        exit /b 1
    )
    echo Downloading all Nutrition5k meals ^(about 1.5 GB^) to %PHOTO_DIR% ...
    python -I "%SCRIPT_DIR%nutrition5k_download.py" "%PHOTO_DIR%" || exit /b 1
)

for /f "usebackq delims=" %%T in (`powershell -NoProfile -Command "Get-Date -Format 'yyyy-MM-dd HH:mm'"`) do set "RUN_DATE=%%T"
set "STAMP=%RUN_DATE: =_%"
set "STAMP=%STAMP::=%"
set "RUN_DIR=%LOCALAPPDATA%\photo-benchmark\runs\%STAMP%"

rem Full path: a Unix find (e.g. from Git) on PATH would search the disk instead of counting lines.
for /f %%N in ('%SystemRoot%\System32\find.exe /c /v "" ^< "%PHOTO_DIR%\labels.csv"') do set /a TOTAL=%%N-1
if %MEALS% GTR %TOTAL% set "MEALS=%TOTAL%"
echo.
set "TEST_NAME=nutrition5k"
if defined BENCHMARK_NAME (
    set "TEST_NAME=%BENCHMARK_NAME%"
) else (
    set /p "TEST_NAME=Test name [nutrition5k]: "
)
echo.
echo Test:    %TEST_NAME%
echo Meals:   first %MEALS% of %TOTAL% in %PHOTO_DIR%\labels.csv, %REPEATS% call(s) per meal per model
echo Models:  enabled models of ai.models in application.yml. Overrides set now:
(set AI_) 2>nul | %SystemRoot%\System32\findstr.exe /i /r "^AI_.*_ENABLED=" || echo          (none)
echo Cost:    about $0.013 per meal and call round with the default 4 models ^(the benchmark calls both stages every time^), $0.045 with all 9.
if not "%BENCHMARK_YES%"=="1" (
    choice /m "Call the paid APIs now"
    if errorlevel 2 exit /b 1
)

mkdir "%RUN_DIR%" 2>nul
echo Running... (log: %RUN_DIR%\test.log)
set "PHOTO_BENCHMARK_DIR=%PHOTO_DIR%"
set "PHOTO_BENCHMARK_MEALS=%MEALS%"
set "PHOTO_BENCHMARK_REPEATS=%REPEATS%"
set "PHOTO_BENCHMARK_OUT=%RUN_DIR%\results.csv"
pushd "%PROJECT_DIR%"
call "%PROJECT_DIR%\gradlew.bat" test --rerun --tests "*PhotoBenchmarkTest" -i --console=plain > "%RUN_DIR%\test.log" 2>&1
set "TEST_EXIT=%ERRORLEVEL%"
popd
if not exist "%RUN_DIR%\results.csv" (
    echo The benchmark failed ^(exit %TEST_EXIT%^). See %RUN_DIR%\test.log
    exit /b 1
)

python -I "%SCRIPT_DIR%report.py" --labels "%PHOTO_DIR%\labels.csv" --name "%TEST_NAME%" --date "%RUN_DATE%" ^
    --run "%RUN_DIR%\results.csv" "%RUN_DIR%\test.log" || exit /b 1
endlocal
