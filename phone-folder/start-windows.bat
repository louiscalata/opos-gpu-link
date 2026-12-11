@echo off
rem OPOS GPU Link: double-click once on a Windows PC.
cd /d "%~dp0"
rem The version check skips the Microsoft Store stub that "python" can be on a PC with no Python.
where py >nul 2>nul && py -3 -c "import sys; sys.exit(sys.version_info < (3,10))" >nul 2>nul && (
  py -3 -B companion\gpu_link_phone_setup.py %*
  goto :ran
)
where python >nul 2>nul && python -c "import sys; sys.exit(sys.version_info < (3,10))" >nul 2>nul && (
  python -B companion\gpu_link_phone_setup.py %*
  goto :ran
)
echo GPU Link needs Python 3.10 or newer from python.org.
pause
exit /b 1
:ran
set "RC=%ERRORLEVEL%"
if not "%RC%"=="0" pause
exit /b %RC%
