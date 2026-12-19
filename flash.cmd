@echo off
setlocal
set PLATFORMIO_CORE_DIR=D:\PlatformIO
set PIP_CACHE_DIR=D:\pip-cache
set TEMP=D:\PlatformIO\temp
set TMP=D:\PlatformIO\temp
set PYTHONUTF8=1
set PYTHONIOENCODING=utf-8
set ENV_NAME=%1
if "%ENV_NAME%"=="" set ENV_NAME=esp32cam
pio run -e %ENV_NAME% -t upload
exit /b %errorlevel%
