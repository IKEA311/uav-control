@echo off
chcp 65001 >nul
rem 攻击用例测试，需先启动服务（run.bat）
call "%~dp0env.bat"
java -jar "%~dp0target\uav-control-0.1.0.jar" ^
  --spring.main.web-application-type=none ^
  --attack.enabled=true ^
  --sim.target=http://localhost:8080
