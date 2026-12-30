# Включает ИИ для телефона. Пока открыто это окно, телефон может обращаться к модели.
. (Join-Path $PSScriptRoot 'common.ps1')
Use-FoldersHere
if (-not (Test-Path $Ollama)) { Stop-WithMessage 'Сначала запустите install.bat.' }
if (Test-Server) { Stop-WithMessage 'Ollama уже запущена, возможно, в другом окне.' }

$server = Start-Server
$models = @((Invoke-RestMethod "$Local/api/tags").models | ForEach-Object { $_.name })
if ($models.Count -eq 0) {
    Stop-Process -Id $server.Id -Force
    Stop-WithMessage 'Модель ещё не скачана. Запустите install.bat.'
}
$model = $models[0]
if ($models -contains 'gemma4:12b') { $model = 'gemma4:12b' }

Write-Host "Загружаю модель $model в память. С жёсткого диска это может занять пару минут..."
$body = @{ model = $model; keep_alive = '2h'; options = @{ num_ctx = $ContextTokens } } | ConvertTo-Json
try {
    Invoke-RestMethod "$Local/api/generate" -Method Post -Body $body -ContentType 'application/json' -TimeoutSec 600 | Out-Null
} catch {
    Write-Host "Модель не загрузилась: $($_.Exception.Message)" -ForegroundColor Yellow
}

# Сначала настоящие Wi-Fi и кабель: у VPN на компьютере свой адрес, и телефон его не видит.
$real = @(Get-NetAdapter -Physical -ErrorAction SilentlyContinue | ForEach-Object { $_.ifIndex })
$address = Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway } |
    Sort-Object { $real -notcontains $_.InterfaceIndex } |
    ForEach-Object { $_.IPv4Address.IPAddress } | Select-Object -First 1
Write-Host ''
Write-Host 'ИИ работает. Не закрывайте это окно, пока читаете.' -ForegroundColor Green
if (-not (Test-PhoneAllowed)) {
    Write-Host 'Телефон может не подключиться: нет разрешения брандмауэра. Запустите allow-phone.bat.' -ForegroundColor Yellow
}
Write-Host "В приложении: Настройки, «Найти компьютер». Если не найдёт, введите адрес $address"

# Голос и доступ вне дома, если он настроен через away.bat.
$gateProcess = $null
$speaks = Test-Voice
$away = Test-Path (Join-Path $GateData 'access.json')
Write-Host ''
if (-not $speaks) {
    Write-Host 'Голосов для чтения пока нет. Чтобы они появились, запустите install.bat.'
} elseif (-not (Test-Voice $WorldFiles $WorldVoice)) {
    Write-Host 'Русского голоса для чтения пока нет. Чтобы он появился, запустите install.bat.'
}
if ((Test-Path $Gate) -and ($speaks -or $away)) {
    if ($speaks) { Write-Host 'Загружаю голоса для чтения...' }
    if ($away) { Write-Host 'Вне дома: подключаюсь к интернету...' }
    New-Item -ItemType Directory -Force -Path $GateData | Out-Null
    try {
        $gateProcess = Start-Process -FilePath $Gate -ArgumentList 'run', "`"$GateData`"", "`"$Voice`"", "`"$Words`"" -NoNewWindow -PassThru
    } catch {
        Write-Host "Программа для голоса и доступа вне дома не запустилась: $($_.Exception.Message)" -ForegroundColor Yellow
    }
}
try {
    Wait-Process -Id $server.Id
} finally {
    if ($gateProcess -and -not $gateProcess.HasExited) { Stop-Process -Id $gateProcess.Id -Force }
}
