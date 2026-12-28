# Общие настройки. Все файлы Ollama и моделей лежат рядом с этим скриптом.
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8

$Root = $PSScriptRoot
$Ollama = Join-Path $Root 'ollama\ollama.exe'
$Port = 11434
$Local = "http://127.0.0.1:$Port"
# Должно совпадать с CONTEXT_TOKENS в приложении, иначе модель загрузится второй раз.
$ContextTokens = 16384

function Stop-WithMessage($text) {
    Write-Host ''
    Write-Host $text -ForegroundColor Red
    exit 1
}

function Use-FoldersHere {
    if ($Root.StartsWith($env:SystemDrive, [StringComparison]::OrdinalIgnoreCase)) {
        Stop-WithMessage "Папка лежит на диске $env:SystemDrive. Перенеси её на диск D, например в D:\AI, и запусти снова."
    }
    # Только для этого окна: ключи, кэш и временные файлы тоже остаются здесь, а не на диске C.
    $folders = @{
        OLLAMA_MODELS = 'models'
        USERPROFILE   = 'data'
        LOCALAPPDATA  = 'data\local'
        APPDATA       = 'data\roaming'
        TEMP          = 'data\temp'
        TMP           = 'data\temp'
    }
    foreach ($name in $folders.Keys) {
        $path = Join-Path $Root $folders[$name]
        New-Item -ItemType Directory -Force -Path $path | Out-Null
        Set-Item "env:$name" $path
    }
    $env:OLLAMA_HOST = "0.0.0.0:$Port"
    $env:OLLAMA_NO_CLOUD = '1'
    $env:OLLAMA_MAX_LOADED_MODELS = '1'
    $env:OLLAMA_NUM_PARALLEL = '1'
}

function Test-Server {
    try {
        Invoke-RestMethod "$Local/api/version" -TimeoutSec 3 | Out-Null
        return $true
    } catch {
        return $false
    }
}

# Запускает сервер в этом же окне: закроешь окно, и он остановится.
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
