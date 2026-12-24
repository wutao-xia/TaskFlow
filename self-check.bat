@echo off
set ROOT=E:\TaskFlow
set JDK=D:\Program Files\Java\jdk-21\bin

echo [1/3] compile
dir /s /b "%ROOT%\src\*.java" > "%TEMP%\tf_src.txt"
"%JDK%\javac.exe" -encoding UTF-8 -nowarn -d "%ROOT%\build\classes" -cp "%ROOT%\lib\*" "@%TEMP%\tf_src.txt"
set JC=%errorlevel%
del "%TEMP%\tf_src.txt" >nul 2>nul
if not "%JC%"=="0" goto compile_fail
xcopy "%ROOT%\resources\*" "%ROOT%\build\classes\" /E /Y /Q >nul

echo [2/3] selftest
"%JDK%\java.exe" -Dfile.encoding=UTF-8 -Dtaskflow.data.dir=%ROOT%\build\rand-data -cp "%ROOT%\build\classes;%ROOT%\lib\*" com.taskflow.SelfTest
if errorlevel 1 goto fail

echo [3/3] ui smoke
"%JDK%\java.exe" -Dfile.encoding=UTF-8 -Dtaskflow.data.dir=%ROOT%\build\rand-data -Dtaskflow.smoke=true -cp "%ROOT%\build\classes;%ROOT%\lib\*" com.taskflow.Launcher
if errorlevel 1 goto fail

echo ===== ALL PASSED =====
exit /b 0

:compile_fail
echo COMPILE FAILED
exit /b 1

:fail
echo SOME CHECKS FAILED
exit /b 1
