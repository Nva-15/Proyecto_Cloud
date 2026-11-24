@echo off
rem Panaderia Los Andes: doble clic para abrir el menu (levantar, Workbench, Cloudflare, estado, demo, reparar, apagar).
rem Tambien acepta una accion directa:  panaderia.cmd levantar | workbench | tunel | estado | demo | reparar | apagar
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\panaderia.ps1" %*
if "%~1"=="" pause
