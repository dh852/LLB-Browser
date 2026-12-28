# Разрешает телефону из домашней сети подключаться к модели на этом компьютере.
. (Join-Path $PSScriptRoot 'common.ps1')
if ((Allow-Phone) -or (Repeat-AllowPhone)) {
    Write-Host 'Готово. Телефон может подключаться.' -ForegroundColor Green
} else {
    exit 1
}
