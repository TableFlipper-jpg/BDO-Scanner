@echo off
rem Option B: the website stays on Render, the scanner runs on THIS computer.
rem   1. the backend (Server.java, only the /api part) on port 5000
rem   2. the scanner (bdo-test\Main.java), which scans each uploaded screenshot
rem   3. ngrok, which gives this computer a fixed public address the Render website talks to
rem One-time setup: see the comments at NGROK_DOMAIN below. Close the three windows to stop.
cd /d "%~dp0"

rem Your free ngrok address (dashboard.ngrok.com > Domains). Also put it in main.js as PC_BACKEND.
set NGROK_DOMAIN=overlying-levitator-tingle.ngrok-free.dev

rem Uploads from the website go to their own folder (Screenshots\Uploads), apart from your own screenshots.
rem Both programs below inherit this. Look in there now and then, and delete old uploads when you like.
set "BDO_UPLOADS=%~dp0Screenshots\Uploads"
if not exist "%BDO_UPLOADS%" mkdir "%BDO_UPLOADS%"

rem The backend is compiled together with mathCalc (storage values and market prices), into bin\server
start "BDO backend" cmd /k "javac -d bin\server Server.java mathCalc\*.java && set BDO_API_ONLY=1&& java -cp bin\server Server"
rem The scanner is compiled fresh every start (into bin\scanner, so the newest code always runs; plain
rem "java Main" would run whatever old Main.class is lying in bdo-test).
start "BDO scanner" cmd /k "javac -d bin\scanner bdo-test\*.java && java -cp bin\scanner Main"

where ngrok >nul 2>nul
if errorlevel 1 (
    echo ngrok is not installed, so the website on Render cannot reach this computer yet.
    echo Install it with:  winget install ngrok.ngrok   then run:  ngrok config add-authtoken YOUR-TOKEN
    pause
    exit /b
)
start "BDO tunnel" cmd /k ngrok http --url=%NGROK_DOMAIN% 5000
