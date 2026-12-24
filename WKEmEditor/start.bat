@echo off
cd /d "%~dp0"
node server/main.js --open
if errorlevel 1 pause
