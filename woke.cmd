@echo off
setlocal
cd /d "%~dp0"
if "%1 %2"=="web dev" (
  if not exist web\node_modules\vite (
    pushd web
    call npm ci
    if errorlevel 1 exit /b 1
    popd
  )
  node web\dev.mjs %3
  exit /b
)
call gradlew.bat --console=plain -q :desktop:server:installDist
if errorlevel 1 exit /b 1
call desktop\server\build\install\woke\bin\woke.bat %*
