@echo off
chcp 65001 >nul
call "%~dp0env.bat"
call mvn -s "%MAVEN_SETTINGS%" -q -DskipTests clean package
if errorlevel 1 (echo BUILD FAILED & exit /b 1)
echo BUILD OK -> target\uav-control-0.1.0.jar
