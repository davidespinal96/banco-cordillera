@echo off
setlocal
call "%~dp0mvnw.cmd" -f "%~dp0server\pom.xml" test
if errorlevel 1 exit /b %errorlevel%
call npm --prefix "%~dp0client" test
if errorlevel 1 exit /b %errorlevel%
echo Todas las pruebas finalizaron correctamente.
