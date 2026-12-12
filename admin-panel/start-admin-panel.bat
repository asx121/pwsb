@echo off
title PWSB - Public Warning System Bharat Admin Server
cd /d "%~dp0"
echo Starting PWSB Zero-CORS Admin Panel Server on http://localhost:8080 ...
python server.py
if errorlevel 1 (
    py server.py
)
pause
