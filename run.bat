@echo off
chcp 65001 >nul
call "%~dp0env.bat"
if not exist "%~dp0target\uav-control-0.1.0.jar" call "%~dp0build.bat"
java -jar "%~dp0target\uav-control-0.1.0.jar"
