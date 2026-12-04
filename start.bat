@echo off
rem Starts the BDO Scanner on this computer: the website (Server.java) and the scanner (bdo-test\Main.java).
rem Uploads from the website are saved to the Screenshots folder, which the scanner watches and scans.
rem Close the two windows (or press Ctrl+C in them) to stop.
cd /d "%~dp0"
start "BDO website" cmd /k java Server.java
start "BDO scanner" cmd /k "cd bdo-test && java Main"
timeout /t 3 /nobreak >nul
start "" http://localhost:5000
