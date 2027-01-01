# Общие настройки. Все файлы Ollama и моделей лежат рядом с этим скриптом.
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8

$Root = $PSScriptRoot
$Ollama = Join-Path $Root 'ollama\ollama.exe'
$Port = 11434
$Local = "http://127.0.0.1:$Port"
# Должно совпадать с CONTEXT_TOKENS в приложении, иначе модель загрузится второй раз.
$ContextTokens = 16384

# Голос для чтения. Слова и имена, которых нет в его словаре, лежат в words и приходят вместе с архивом.
$Voice = Join-Path $Root 'voice'
$Words = Join-Path $Root 'words'
$VoiceFiles = 'model.onnx', 'voices.bin', 'tokens.txt', 'lexicon-us-en.txt'
$VoiceLibraries = 'onnxruntime.dll', 'sherpa-onnx-c-api.dll'
# Голос для русского и других языков. Имена должны совпадать с gate/supertonic.go.
$WorldVoice = Join-Path $Voice 'world'
$WorldFiles = 'duration_predictor.int8.onnx', 'text_encoder.int8.onnx', 'vector_estimator.int8.onnx', 'vocoder.int8.onnx',
    'tts.json', 'unicode_indexer.bin', 'voice.bin'

function Test-Voice($files = ($VoiceFiles + $VoiceLibraries), $folder = $Voice) {
    return -not ($files | Where-Object { -not (Test-Path (Join-Path $folder $_)) })
}

# Голос и доступ вне дома: программа и её данные (вход в Tailscale, ключ для телефона).
$Gate = Join-Path $Root 'llb-gate.exe'
$GateData = Join-Path $Root 'data\away'
# Должен совпадать с homePort в gate/main.go и PAIR_PORT в приложении.
$GatePort = 11435

function Stop-WithMessage($text) {
    Write-Host ''
    Write-Host $text -ForegroundColor Red
    exit 1
}

function Use-FoldersHere {
    # Только для этого окна: ключи, кэш и временные файлы тоже остаются здесь, чтобы всё удалялось вместе с папкой.
    $folders = @{
        OLLAMA_MODELS = 'models'
        USERPROFILE   = 'data'
        LOCALAPPDATA  = 'data\local'
        APPDATA       = 'data\roaming'
        TEMP          = 'data\temp'
        TMP           = 'data\temp'
    }
    $script:WindowsFolders = @{}
    foreach ($name in $folders.Keys) {
        $script:WindowsFolders[$name] = (Get-Item "env:$name" -ErrorAction SilentlyContinue).Value
        $path = Join-Path $Root $folders[$name]
        New-Item -ItemType Directory -Force -Path $path | Out-Null
        Set-Item "env:$name" $path
    }
    $env:OLLAMA_HOST = "0.0.0.0:$Port"
    $env:OLLAMA_NO_CLOUD = '1'
    $env:OLLAMA_MAX_LOADED_MODELS = '1'
    $env:OLLAMA_NUM_PARALLEL = '1'
}

# Возвращает этому окну обычные папки Windows.
function Restore-Folders {
    foreach ($name in $script:WindowsFolders.Keys) { Set-Item "env:$name" $script:WindowsFolders[$name] }
}

function Test-Server {
    try {
        Invoke-RestMethod "$Local/api/version" -TimeoutSec 3 | Out-Null
        return $true
    } catch {
        return $false
    }
}

# Запускает сервер в этом же окне: закроете окно, и он остановится.
function Start-Server {
    $server = Start-Process -FilePath $Ollama -ArgumentList 'serve' -NoNewWindow -PassThru `
        -RedirectStandardError (Join-Path $Root 'data\server.log')
    for ($i = 0; $i -lt 60; $i++) {
        if (Test-Server) { return $server }
        if ($server.HasExited) { break }
        Start-Sleep -Seconds 1
    }
    Stop-WithMessage "Ollama не запустилась. Подробности в файле $Root\data\server.log"
}

# Разрешения брандмауэра: для модели и для программы, которая передаёт телефону голос и ключ. Оба только для домашней сети.
$ModelRule = @{ Name = 'Learn Language Browser AI'; Program = $Ollama; Port = $Port }
$GateRule = @{ Name = 'Learn Language Browser away'; Program = $Gate; Port = $GatePort }

function Test-PhoneAllowed($rule = $ModelRule) {
    return [bool](Get-NetFirewallRule -DisplayName $rule.Name -ErrorAction SilentlyContinue)
}

# Просит Windows пускать к программе устройства из домашней сети. Возвращает $true, если правило есть.
# Вызывать до Use-FoldersHere или после Restore-Folders: окно с запросом прав должно открываться с обычными настройками Windows.
function Allow-Phone($rule = $ModelRule) {
    if (Test-PhoneAllowed $rule) { return $true }
    Write-Host 'Сейчас Windows спросит разрешение на изменение брандмауэра. Нажмите «Да».'
    Write-Host 'Если окна не видно, посмотрите на панель задач: там может мигать значок щита.'
    Write-Host 'Windows закрывает этот запрос сама примерно через две минуты.'
    $report = Join-Path $Root 'firewall-error.txt'
    Remove-Item $report -ErrorAction SilentlyContinue
    $program = $rule.Program.Replace("'", "''")
    $reportPath = $report.Replace("'", "''")
    # Адреса вне домашней сети правило не пропускает.
    $command = "try { New-NetFirewallRule -DisplayName '$($rule.Name)' -Direction Inbound -Action Allow -Protocol TCP " +
        "-LocalPort $($rule.Port) -RemoteAddress LocalSubnet -Program '$program' -ErrorAction Stop } " +
        "catch { `$_ | Out-String | Set-Content -Encoding UTF8 '$reportPath' }"
    $encoded = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($command))
    $problem = $null
    try {
        Start-Process powershell.exe -Verb RunAs -Wait -ArgumentList "-NoProfile -EncodedCommand $encoded"
    } catch {
        $problem = $_.Exception.Message
    }
    if (Test-PhoneAllowed $rule) { return $true }
    if (Test-Path $report) {
        $problem = (Get-Content -Raw -Encoding UTF8 $report).Trim()
        Remove-Item $report
    }
    if (-not $problem) { $problem = 'Windows не сообщила причину.' }
    Write-Host 'Разрешение для телефона пока не создано. Ответ Windows:' -ForegroundColor Yellow
    Write-Host $problem -ForegroundColor Yellow
    return $false
}

# Человек мог отойти, и запрос Windows закрылся сам. Предлагает показать его снова.
function Repeat-AllowPhone($rule = $ModelRule) {
    while ($true) {
        Write-Host ''
        $answer = Read-Host 'Нажмите Enter, чтобы показать запрос ещё раз. Чтобы закончить без него, напишите n и нажмите Enter'
        if ($answer -eq 'n') { return $false }
        if (Allow-Phone $rule) { return $true }
    }
}
