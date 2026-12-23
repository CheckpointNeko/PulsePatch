@echo off
setlocal
set "JAVA=java"
set "TOOL=%~dp0publisher.jar"
if exist "%~dp0jdk.local" set /p "JAVA_HOME="<"%~dp0jdk.local"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java.exe"
if not exist "%TOOL%" set "TOOL=%~dp0dist\publisher.jar"
"%JAVA%" -jar "%TOOL%" %*
exit /b %ERRORLEVEL%
