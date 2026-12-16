@echo off
title Testar no celular - Barbearia Oliveira
cd /d "%~dp0"
set "FRONT=%~dp0..\..\BarbeariaOliveira-FrontEnd"

rem Descobre o IP do PC na rede Wi-Fi/cabo (o adaptador que tem gateway)
for /f "usebackq delims=" %%i in (`powershell -NoProfile -Command "(Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -ne $null -and $_.NetAdapter.Status -eq 'Up' } | Select-Object -First 1).IPv4Address.IPAddress"`) do set "IP=%%i"
if "%IP%"=="" (
  echo Nao consegui descobrir o IP. Confira se o PC esta conectado na rede.
  pause
  exit /b 1
)

rem Notificacoes (lembretes): chaves de TESTE geradas neste PC, guardadas em
rem .push-local.cmd (fora do Git). Producao usa outras chaves, no Railway.
if exist ".push-local.cmd" goto :pushpronto
echo Gerando chaves de teste para as notificacoes (so na primeira vez)...
call npx --yes web-push generate-vapid-keys --json > "%TEMP%\vapid-barbearia.json"
powershell -NoProfile -Command "$k = Get-Content -Raw $env:TEMP\vapid-barbearia.json | ConvertFrom-Json; Set-Content -Encoding ascii -Path '.push-local.cmd' -Value ('set PUSH_CHAVE_PUBLICA=' + $k.publicKey), ('set PUSH_CHAVE_PRIVADA=' + $k.privateKey)"
del "%TEMP%\vapid-barbearia.json" 2>nul
:pushpronto
if exist ".push-local.cmd" call ".push-local.cmd"
if exist ".push-local.cmd" set "PUSH_HABILITADO=true"

rem API: aceita chamadas do site aberto pelo IP; Telegram desligado no teste local
start "API (teste celular)" cmd /k "set CORS_ORIGENS=http://%IP%:5173,http://localhost:5173&& set TELEGRAM_HABILITADO=false&& mvnw.cmd spring-boot:run"

rem Site: aponta para a API pelo IP e fica visivel na rede (--host)
start "Site (teste celular)" /d "%FRONT%" cmd /k "set VITE_API_URL=http://%IP%:8080&& (if not exist node_modules npm install) & npm run dev -- --host"

echo.
echo  ============================================================
echo    No celular (mesmo Wi-Fi do PC), abra:
echo.
echo        http://%IP%:5173
echo.
echo    Aguarde uns 30 segundos a API subir antes de agendar.
echo    LEMBRETES (notificacao) pelo IP: no Chrome do celular abra
echo        chrome://flags/#unsafely-treat-insecure-origin-as-secure
echo    cole  http://%IP%:5173  , mude para Enabled e toque Relaunch.
echo.
echo    Se o Windows perguntar sobre o Firewall, permita em
echo    "Redes privadas" (para Java e para Node.js).
echo  ============================================================
echo.
pause
