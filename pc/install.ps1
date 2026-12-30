# Ставит Ollama и языковую модель в папку, где лежит этот файл.
param([string]$Model = 'gemma4:12b')
. (Join-Path $PSScriptRoot 'common.ps1')
Assert-NotSystemDrive

Write-Host '1/3. Разрешаю телефону подключаться к этому компьютеру.' -ForegroundColor Cyan
$allowed = Allow-Phone
Use-FoldersHere

$drive = Get-PSDrive -Name $Root.Substring(0, 1)
if ($drive.Free -lt 20GB) { Stop-WithMessage 'На этом диске нужно не меньше 20 ГБ свободного места.' }

if (-not (Test-Path $Ollama)) {
    $zip = Join-Path $Root 'data\ollama.zip'
    Write-Host '2/3. Скачиваю Ollama, около 1,8 ГБ...' -ForegroundColor Cyan
    & curl.exe -fL --retry 5 -C - -o $zip 'https://github.com/ollama/ollama/releases/latest/download/ollama-windows-amd64.zip'
    if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'Не удалось скачать. Проверьте интернет и запустите install.bat ещё раз: загрузка продолжится.' }
    Write-Host 'Распаковываю...'
    $target = Join-Path $Root 'ollama'
    New-Item -ItemType Directory -Force -Path $target | Out-Null
    & tar.exe -xf $zip -C $target
    if ($LASTEXITCODE -ne 0) {
        Remove-Item $zip, $target -Recurse -Force
        Stop-WithMessage 'Архив скачался с ошибкой. Запустите install.bat ещё раз.'
    }
    Remove-Item $zip
} else {
    Write-Host '2/3. Ollama уже установлена.' -ForegroundColor Cyan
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
if (-not $pulled) { Stop-WithMessage 'Модель не скачалась. Запустите install.bat ещё раз: загрузка продолжится.' }

Write-Host ''
if (-not $allowed) {
    Write-Host 'Модель установлена. Осталось разрешить телефону подключаться.' -ForegroundColor Yellow
    Restore-Folders
    $allowed = Repeat-AllowPhone
}
if ($allowed) {
    Write-Host 'Готово. Теперь запустите start-ai.bat.' -ForegroundColor Green
} else {
    Write-Host 'Телефон к модели пока не подключится: нет разрешения брандмауэра.' -ForegroundColor Yellow
    Write-Host 'Его можно дать позже: запустите allow-phone.bat.' -ForegroundColor Yellow
}
