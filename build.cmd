@echo off
setlocal
cd /d "%~dp0"
set "JDK=%JAVA_HOME%"
if exist "jdk.local" set /p "JDK="<"jdk.local"
set "JAVA=java"
if defined JDK set "JAVA=%JDK%\bin\java.exe"
if /i "%~1"=="test" goto verify
"%JAVA%" Build.java
exit /b %ERRORLEVEL%
:verify
"%JAVA%" -cp dist\publisher.jar Verify.java
exit /b %ERRORLEVEL%
