@echo off
setlocal enabledelayedexpansion

set "ADB=E:\Android\Sdk\platform-tools\adb.exe"
set "SDK_DIR=E:\Android\Sdk"

if "%~1"=="" goto :usage
if "%~1"=="/?" goto :usage
if "%~1"=="-h" goto :usage
if "%~1"=="--help" goto :usage

set "PROJECT=%~1"
set "BUILD_TYPE=debug"
set "DO_CLEAN=0"
set "FLAVOR="

shift
:parse_args
if "%~1"=="" goto :done_args
if /i "%~1"=="release" (
    set "BUILD_TYPE=release"
) else if /i "%~1"=="clean" (
    set "DO_CLEAN=1"
) else (
    set "FLAVOR=%~1"
)
shift
goto :parse_args
:done_args

rem Any non-keyword argument is treated as a Gradle product flavor (generic, not project-specific).
rem assemble<Flavor><BuildType>, e.g. full + debug -> assembleFullDebug.
set "TASK=assemble"
if defined FLAVOR (
    set "FLAVOR_FIRST=!FLAVOR:~0,1!"
    for %%L in (A B C D E F G H I J K L M N O P Q R S T U V W X Y Z) do (
        if /i "!FLAVOR_FIRST!"=="%%L" set "FLAVOR_FIRST=%%L"
    )
    set "TASK=!TASK!!FLAVOR_FIRST!!FLAVOR:~1!"
)
if /i "%BUILD_TYPE%"=="release" (
    set "TASK=!TASK!Release"
) else (
    set "TASK=!TASK!Debug"
)

set "PROJECT_DIR=%~dp0%PROJECT%"
if not exist "%PROJECT_DIR%" (
    echo [ERROR] Project folder not found: %PROJECT%
    exit /b 1
)
if not exist "%PROJECT_DIR%\gradlew.bat" (
    if exist "%PROJECT_DIR%\android\gradlew.bat" (
        set "PROJECT_DIR=!PROJECT_DIR!\android"
        echo        Detected Android subproject: %PROJECT%\android
    ) else (
        echo [ERROR] gradlew.bat not found in %PROJECT%
        exit /b 1
    )
)

echo [1/5] Checking device connection...
set "DEVICE_COUNT=0"
for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices') do (
    if "%%b"=="device" (
        set /a "DEVICE_COUNT+=1"
        set "DEVICE_!DEVICE_COUNT!=%%a"
    )
)

if "%DEVICE_COUNT%"=="0" (
    echo [ERROR] No device connected. Please connect a device or start an emulator.
    echo         Run: adb devices to check.
    exit /b 1
)

if "%DEVICE_COUNT%"=="1" (
    set "DEVICE_ID=!DEVICE_1!"
    echo        Device: !DEVICE_ID!
    goto :device_selected
)

echo        Found %DEVICE_COUNT% devices:
for /l %%i in (1,1,%DEVICE_COUNT%) do (
    echo          [%%i] !DEVICE_%%i!
)
echo.
set /p "DEVICE_CHOICE=Select device [1-%DEVICE_COUNT%]: "

if "!DEVICE_CHOICE!"=="" goto :invalid_choice
if !DEVICE_CHOICE! LSS 1 goto :invalid_choice
if !DEVICE_CHOICE! GTR %DEVICE_COUNT% goto :invalid_choice

set "DEVICE_ID=!DEVICE_%DEVICE_CHOICE%!"
echo        Selected: !DEVICE_ID!
goto :device_selected

:invalid_choice
echo [ERROR] Invalid selection. Please enter a number between 1 and %DEVICE_COUNT%.
exit /b 1

:device_selected

echo [2/5] Building !TASK! APK...

set "PRE_BUILD_HOOK=%PROJECT_DIR%\hooks\pre-build.bat"
if exist "%PRE_BUILD_HOOK%" (
    echo        [hook] hooks\pre-build.bat
    call "%PRE_BUILD_HOOK%" "%BUILD_TYPE%"
    if errorlevel 1 (
        echo [ERROR] pre-build hook failed: %PRE_BUILD_HOOK%
        exit /b 1
    )
)

if "%DO_CLEAN%"=="1" (
    echo        Cleaning previous build...
    pushd "%PROJECT_DIR%"
    call gradlew.bat clean >nul 2>&1
    popd
)

pushd "%PROJECT_DIR%"
call gradlew.bat !TASK! 2>&1
if errorlevel 1 (
    popd
    echo [ERROR] Build failed.
    exit /b 1
)
popd

echo [3/5] Finding APK...
set "APK_ROOT=%PROJECT_DIR%\app\build\outputs\apk"
if defined FLAVOR (
    set "APK_DIR=!APK_ROOT!\!FLAVOR!\%BUILD_TYPE%"
) else (
    set "APK_DIR=!APK_ROOT!\%BUILD_TYPE%"
)

rem Use the exact output dir only when it cannot be a stale pre-flavor folder:
rem with a flavor specified, or when outputs\apk has no flavor subdirectories.
set "HAS_FLAVOR_DIRS=0"
if exist "!APK_ROOT!" (
    for /d %%d in ("!APK_ROOT!\*") do (
        if /i not "%%~nxd"=="debug" if /i not "%%~nxd"=="release" set "HAS_FLAVOR_DIRS=1"
    )
)
set "ALLOW_EXACT=0"
if defined FLAVOR set "ALLOW_EXACT=1"
if not defined FLAVOR if "!HAS_FLAVOR_DIRS!"=="0" set "ALLOW_EXACT=1"

set "APK_PATH="
if "!ALLOW_EXACT!"=="1" if exist "!APK_DIR!" (
    for %%f in ("!APK_DIR!\*.apk") do set "APK_PATH=%%f"
)

if not defined APK_PATH (
    echo        No APK in !APK_DIR!, scanning !APK_ROOT! for %BUILD_TYPE% APKs...
    set "APK_COUNT=0"
    for /f "delims=" %%f in ('dir /b /s /o-d "!APK_ROOT!\*.apk" 2^>nul ^| findstr /i /c:"%BUILD_TYPE%"') do (
        set /a "APK_COUNT+=1"
        set "APK_CANDIDATE_!APK_COUNT!=%%f"
        if !APK_COUNT! LEQ 10 echo          [!APK_COUNT!] %%f
    )
    if "!APK_COUNT!"=="0" (
        echo [ERROR] APK not found in !APK_ROOT!
        exit /b 1
    )
    if defined FLAVOR (
        set "APK_PATH=!APK_CANDIDATE_1!"
    ) else if "!APK_COUNT!"=="1" (
        set "APK_PATH=!APK_CANDIDATE_1!"
    ) else (
        echo [ERROR] Multiple matching APKs found. Please specify a flavor name, e.g.:
        if /i "%BUILD_TYPE%"=="release" (
            echo         install %PROJECT% ^<flavor^> release
        ) else (
            echo         install %PROJECT% ^<flavor^>
        )
        exit /b 1
    )
)

if not defined APK_PATH (
    echo [ERROR] APK not found in !APK_DIR!
    exit /b 1
)

for %%f in ("%APK_PATH%") do set "APK_SIZE=%%~zf"
set /a "APK_SIZE_MB=%APK_SIZE% / 1048576"
echo        APK: %APK_PATH%
echo        Size: %APK_SIZE_MB% MB

echo [4/5] Installing APK...
"%ADB%" -s "%DEVICE_ID%" install -r "%APK_PATH%" 2>&1
if errorlevel 1 (
    echo [ERROR] Install failed.
    exit /b 1
)

echo [5/5] Launching app...
set "PKG_NAME="
for /f "tokens=2 delims==" %%a in ('findstr /r "applicationId" "%PROJECT_DIR%\app\build.gradle.kts"') do (
    set "RAW=%%a"
    set "RAW=!RAW: =!"
    set "RAW=!RAW:"=!"
    set "PKG_NAME=!RAW!"
)
if "%PKG_NAME%"=="" (
    echo        [WARN] Could not read applicationId from build.gradle.kts, skipping launch.
    goto :done
)

"%ADB%" -s "%DEVICE_ID%" shell monkey -p "%PKG_NAME%" -c android.intent.category.LAUNCHER 1 >nul 2>&1
if errorlevel 1 (
    echo        [WARN] Failed to launch app automatically.
) else (
    echo        App launched: %PKG_NAME%
)

:done
echo.
echo ===== Done =====
echo Project:  %PROJECT%
echo Build:    %BUILD_TYPE%
if defined FLAVOR echo Flavor:   %FLAVOR%
echo APK:      %APK_PATH%
echo Device:   %DEVICE_ID%
echo.
exit /b 0

:usage
echo Usage: install ^<project-folder^> [flavor] [release] [clean]
echo.
echo Parameters:
echo   project-folder   Project folder name (required)
echo   flavor           Gradle product flavor / variant prefix, e.g. full, lite (optional)
echo                    Any argument other than release/clean is treated as flavor.
echo   release          Build release APK (default: debug)
echo   clean            Clean before building
echo.
echo Note: if ^<android-dir^>\hooks\pre-build.bat exists, it is run before the
echo       build. Projects use it for extra setup (e.g. WalletLoginDemo writes
echo       backend.url into local.properties).
echo.
echo Examples:
echo   install WalletLoginDemo
echo   install ShotOCR
echo   install ShotOCR release clean
echo   install YiTang full
echo   install YiTang lite
echo   install YiTang lite release
echo   install OnDeviceOcr
echo   install OnDeviceTranslate
echo   install OnDeviceLlm
echo.
exit /b 0
