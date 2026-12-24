@echo off
rem TaskFlow UI self-test. Runs in-process (no Robot / no focus stealing).
rem Exit 0 = all checks passed, 1 = at least one check failed.
setlocal
set BASE=%~dp0
if "%JAVA_HOME%"=="" (set JAVA_EXE=java) else (set JAVA_EXE=%JAVA_HOME%\bin\java.exe)
"%JAVA_EXE%" -Dfile.encoding=UTF-8 -Dtaskflow.uitest=true -Dtaskflow.seed=true -Dtaskflow.data.dir=%BASE%build\uitest-data -Dtaskflow.preview.w=1400 -Dtaskflow.preview.h=840 -cp "%BASE%build\classes;%BASE%lib\*" com.taskflow.Launcher
echo exit=%ERRORLEVEL%
