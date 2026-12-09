@echo off
rem Starts the BDO Scanner on this computer: the website (Server.java) and the scanner (bdo-test\Main.java).
rem Uploads from the website are saved to Screenshots\Uploads, which the scanner watches and scans.
rem Close the two windows (or press Ctrl+C in them) to stop.
cd /d "%~dp0"
rem Both programs read the folder from BDO_UPLOADS, so they always use the same one.
set "BDO_UPLOADS=%~dp0Screenshots\Uploads"
if not exist "%BDO_UPLOADS%" mkdir "%BDO_UPLOADS%"
rem The website is compiled together with mathCalc (storage values and market prices), into bin\server
start "BDO website" cmd /k "javac -d bin\server Server.java mathCalc\*.java && java -cp bin\server Server"
rem The scanner is compiled fresh every start, into bin\scanner (plain "java Main" would run an old Main.class)
start "BDO scanner" cmd /k "javac -d bin\scanner bdo-test\*.java && java -cp bin\scanner Main"
timeout /t 3 /nobreak >nul
start "" http://localhost:5000
