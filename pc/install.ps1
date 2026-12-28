# Ставит Ollama и языковую модель в папку, где лежит этот файл.
param([string]$Model = 'gemma4:12b')
. (Join-Path $PSScriptRoot 'common.ps1')
Use-FoldersHere

$drive = Get-PSDrive -Name $Root.Substring(0, 1)
if ($drive.Free -lt 20GB) { Stop-WithMessage 'На этом диске нужно не меньше 20 ГБ свободного места.' }

if (-not (Test-Path $Ollama)) {
    $zip = Join-Path $Root 'data\ollama.zip'
    Write-Host '1/3. Скачиваю Ollama, около 1,8 ГБ...' -ForegroundColor Cyan
    & curl.exe -fL --retry 5 -C - -o $zip 'https://github.com/ollama/ollama/releases/latest/download/ollama-windows-amd64.zip'
    if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'Не удалось скачать. Проверь интернет и запусти install.bat ещё раз: загрузка продолжится.' }
    Write-Host 'Распаковываю...'
    $target = Join-Path $Root 'ollama'
    New-Item -ItemType Directory -Force -Path $target | Out-Null
    & tar.exe -xf $zip -C $target
    if ($LASTEXITCODE -ne 0) {
        Remove-Item $zip, $target -Recurse -Force
        Stop-WithMessage 'Архив скачался с ошибкой. Запусти install.bat ещё раз.'
    }
    Remove-Item $zip
} else {
    Write-Host '1/3. Ollama уже установлена.' -ForegroundColor Cyan
}

Write-Host '2/3. Разрешаю телефону подключаться к этому компьютеру.' -ForegroundColor Cyan
$rule = 'Learn Language Browser AI'
if (-not (Get-NetFirewallRule -DisplayName $rule -ErrorAction SilentlyContinue)) {
    Write-Host 'Windows спросит разрешение на изменение брандмауэра, нажми «Да».'
    Write-Host 'Доступ получат только устройства из твоей домашней сети.'
    # Адреса вне домашней сети правило не пропускает.
    $command = "New-NetFirewallRule -DisplayName '$rule' -Direction Inbound -Action Allow -Protocol TCP " +
        "-LocalPort $Port -RemoteAddress LocalSubnet -Program '$($Ollama.Replace("'", "''"))'"
    $encoded = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($command))
    try {
        Start-Process powershell.exe -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList "-NoProfile -EncodedCommand $encoded"
    } catch {
        Stop-WithMessage 'Без этого разрешения телефон не увидит компьютер. Запусти install.bat ещё раз и нажми «Да».'
    }
}

Write-Host "3/3. Скачиваю модель $Model, около 8 ГБ..." -ForegroundColor Cyan
$server = $null
if (-not (Test-Server)) { $server = Start-Server }
try {
    & $Ollama pull $Model
    $pulled = $LASTEXITCODE -eq 0
} finally {
    if ($server) { Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue }
}
if (-not $pulled) { Stop-WithMessage 'Модель не скачалась. Запусти install.bat ещё раз: загрузка продолжится.' }

Write-Host ''
Write-Host 'Готово. Теперь запусти start-ai.bat.' -ForegroundColor Green
