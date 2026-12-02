@echo off
chcp 65001 >nul
rem 用法: sim.bat [设备数]   默认 100
set N=%1
if "%N%"=="" set N=100
call "%~dp0env.bat"
java -jar "%~dp0target\uav-control-0.1.0.jar" ^
  --spring.main.web-application-type=none ^
  --sim.enabled=true ^
  --sim.devices=%N% ^
  --sim.target=http://localhost:8080 ^
  --sim.key-version=1
