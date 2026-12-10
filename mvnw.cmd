@echo off
setlocal
set "MAVEN_VERSION=3.10.2"
set "MAVEN_ROOT=%USERPROFILE%\.m2\wrapper\dists\apache-maven-%MAVEN_VERSION%"
set "MAVEN_CMD=%MAVEN_ROOT%\apache-maven-%MAVEN_VERSION%\bin\mvn.cmd"
if not exist "%MAVEN_CMD%" (
  for /f "delims=" %%i in ('powershell -NoProfile -Command "Get-ChildItem '%MAVEN_ROOT%' -Filter mvn.cmd -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName"') do set "MAVEN_CMD=%%i"
)
if not exist "%MAVEN_CMD%" (
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$cache='%MAVEN_ROOT%'; New-Item -ItemType Directory -Force -Path $cache | Out-Null; $zip=Join-Path $cache 'maven.zip'; Invoke-WebRequest 'https://archive.apache.org/dist/maven/maven-3/%MAVEN_VERSION%/binaries/apache-maven-%MAVEN_VERSION%-bin.zip' -OutFile $zip; Expand-Archive -Path $zip -DestinationPath $cache -Force; Remove-Item $zip"
  if errorlevel 1 exit /b 1
  set "MAVEN_CMD=%MAVEN_ROOT%\apache-maven-%MAVEN_VERSION%\bin\mvn.cmd"
)
call "%MAVEN_CMD%" %*
exit /b %errorlevel%
