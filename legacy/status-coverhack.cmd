@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0coverhack.ps1" status %*
