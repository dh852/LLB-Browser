# Настраивает доступ к ИИ вне дома. Запускается один раз, а потом только чтобы добавить ещё один телефон.
. (Join-Path $PSScriptRoot 'common.ps1')
Assert-NotSystemDrive
if (-not (Test-Path $Ollama)) { Stop-WithMessage 'Сначала запусти install.bat.' }
if (-not (Test-Path $Gate)) {
    Stop-WithMessage "Рядом нет файла llb-gate.exe. Распакуй архив ещё раз. Если файл снова пропал, его убрал антивирус."
}
# Без этого Windows может спрашивать про файл из интернета при каждом запуске.
Unblock-File $Gate -ErrorAction SilentlyContinue

if (Test-Server) {
    Write-Host 'Сейчас открыто окно start-ai. Закрой его, а это окно оставь.' -ForegroundColor Yellow
    Write-Host 'Я подожду и продолжу сам.'
    while (Test-Server) { Start-Sleep -Seconds 1 }
    # Вместе с окном закрывается и llb-gate, ему нужно мгновение.
    Start-Sleep -Seconds 2
    Write-Host ''
}

Write-Host 'Сейчас откроется сайт Tailscale. Войди через Google, это бесплатно.' -ForegroundColor Cyan
Write-Host 'Он даёт компьютеру адрес в интернете. На телефон ничего ставить не нужно.'
New-Item -ItemType Directory -Force -Path $GateData | Out-Null
& $Gate setup $GateData
if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'Настройка не закончена. Запусти away.bat ещё раз.' }

Write-Host ''
if (-not ((Allow-Phone $GateRule) -or (Repeat-AllowPhone $GateRule))) {
    Stop-WithMessage 'Без разрешения брандмауэра телефон не получит ключ. Запусти away.bat ещё раз.'
}
Write-Host ''
Write-Host 'Готово. Теперь:' -ForegroundColor Green
Write-Host '1. Запусти start-ai.bat и дождись слов «Вне дома: проверено». В первый раз это может занять минут десять.'
Write-Host '2. На телефоне, пока он в домашнем Wi-Fi, открой в приложении «Настройки». Там появится «Работает и вне дома».'
