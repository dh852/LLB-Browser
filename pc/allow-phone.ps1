# Разрешает телефону из домашней сети подключаться к модели и голосу на этом компьютере.
. (Join-Path $PSScriptRoot 'common.ps1')
$allowed = (Allow-Phone) -or (Repeat-AllowPhone)
if ($allowed -and (Test-Path $Gate)) { $allowed = (Allow-Phone $GateRule) -or (Repeat-AllowPhone $GateRule) }
if ($allowed) {
    Write-Host 'Готово. Телефон может подключаться.' -ForegroundColor Green
} else {
    exit 1
}
