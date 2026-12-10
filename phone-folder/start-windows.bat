@echo off
rem OPOS GPU Link: double-click once on a Windows PC.
cd /d "%~dp0"
where py >nul 2>nul && (py -3 -B companion\gpu_link_phone_setup.py %* & goto :eof)
where python >nul 2>nul && (python -B companion\gpu_link_phone_setup.py %* & goto :eof)
echo GPU Link needs Python 3.10 or newer from python.org.
pause
