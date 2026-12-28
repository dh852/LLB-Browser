@echo off
rem ASCII only: Russian messages are in the .ps1 files.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0allow-phone.ps1"
pause
