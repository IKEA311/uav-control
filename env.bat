@echo off
rem 把工具链固定在当前目录，不写系统环境变量
set "PROJ=%~dp0"
for /d %%i in ("%PROJ%..\.toolchain\jdk-17*") do set "JAVA_HOME=%%~fi"
set "MAVEN_HOME=%PROJ%..\.toolchain\apache-maven-3.9.9"
set "MAVEN_SETTINGS=%PROJ%..\.toolchain\settings.xml"
set "PATH=%JAVA_HOME%\bin;%MAVEN_HOME%\bin;%PATH%"
echo JAVA_HOME = %JAVA_HOME%
echo MAVEN_HOME = %MAVEN_HOME%
