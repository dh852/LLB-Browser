# Ставит Ollama, языковую модель и голос для чтения в папку, где лежит этот файл.
param([string]$Model = 'gemma4:12b')
. (Join-Path $PSScriptRoot 'common.ps1')

# Всё проверяется до скачивания: подойдёт любой диск и обычная папка.
function Assert-GoodFolder {
    # Ollama в Windows не открывает модель, если в пути есть, например, русские буквы.
    if ($Root -match '[^\x20-\x7E]') {
        Stop-WithMessage "В пути к папке есть буквы не из английского алфавита: $Root`nС ними модель не запустится. Перенесите папку AI, например, прямо на диск, чтобы получилось C:\AI, и запустите install.bat там."
    }
    $probe = Join-Path $Root 'write-test.tmp'
    try {
        [IO.File]::WriteAllText($probe, '')
        [IO.File]::Delete($probe)
    } catch {
        Stop-WithMessage "В эту папку нельзя записывать файлы: $Root`nПеренесите папку AI в обычное место, например, прямо на диск, чтобы получилось C:\AI, и запустите install.bat там."
    }

    # Ollama занимает 2,3 ГБ (и ещё 1,7 ГБ, пока распаковывается), модель 7,5 ГБ, остальное запас.
    $need = 1.5GB
    if (-not (Test-Path $Ollama)) { $need += 2.5GB }
    $name, $tag = $Model -split ':', 2
    if (-not $tag) { $tag = 'latest' }
    if (-not (Test-Path (Join-Path $Root "models\manifests\registry.ollama.ai\library\$name\$tag"))) {
        $need += 8GB
        # То, что скачалось до обрыва, место уже заняло.
        $partial = Get-ChildItem (Join-Path $Root 'models\blobs') -Filter '*-partial' -ErrorAction SilentlyContinue
        $need -= [Math]::Min(8GB, [double]($partial | Measure-Object Length -Sum).Sum)
    }
    # Голос занимает 0,4 ГБ, и ещё столько же, пока распаковывается.
    if (-not (Test-Voice)) { $need += 1GB }
    if (-not (Test-Voice $WorldFiles $WorldVoice)) { $need += 0.4GB }
    try { $drive = [IO.DriveInfo]::new($Root); $free = $drive.AvailableFreeSpace } catch { return }
    if ($free -lt $need) {
        $text = 'На диске {0} свободно {1:0.0} ГБ, а нужно {2:0.0} ГБ.' -f $drive.Name, ($free / 1GB), ($need / 1GB)
        Stop-WithMessage "$text`nОсвободите место или перенесите папку AI на другой диск и запустите install.bat там."
    }
}
Assert-GoodFolder

Write-Host '1/4. Разрешаю телефону подключаться к этому компьютеру.' -ForegroundColor Cyan
$allowed = Allow-Phone
if (Test-Path $Gate) {
    # Без этого Windows может спрашивать про файл из интернета при каждом запуске.
    Unblock-File $Gate -ErrorAction SilentlyContinue
    $allowed = (Allow-Phone $GateRule) -and $allowed
}
Use-FoldersHere

if (-not (Test-Path $Ollama)) {
    $zip = Join-Path $Root 'data\ollama.zip'
    Write-Host '2/4. Скачиваю Ollama, около 1,8 ГБ...' -ForegroundColor Cyan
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
    Write-Host '2/4. Ollama уже установлена.' -ForegroundColor Cyan
}

Write-Host "3/4. Скачиваю модель $Model, около 8 ГБ..." -ForegroundColor Cyan
$server = $null
if (-not (Test-Server)) { $server = Start-Server }
try {
    & $Ollama pull $Model
    $pulled = $LASTEXITCODE -eq 0
} finally {
    if ($server) { Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue }
}
if (-not $pulled) { Stop-WithMessage 'Модель не скачалась. Запустите install.bat ещё раз: загрузка продолжится.' }

# Возвращает $true, если всё скачалось. Без голоса остальное работает, поэтому установка из-за него не останавливается.
function Install-VoicePart($name, $address, $files, $folder = $Voice) {
    if (Test-Voice $files $folder) { return $true }
    $archive = Join-Path $Root "data\$name.tar.bz2"
    & curl.exe -fL --retry 5 -C - -o $archive $address | Out-Host
    if ($LASTEXITCODE -ne 0) { return $false }
    Write-Host 'Распаковываю...'
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    & $Gate unpack $archive $folder @files | Out-Host
    $unpacked = $LASTEXITCODE -eq 0
    # Испорченный архив тоже удаляется, чтобы в следующий раз скачаться заново.
    Remove-Item $archive
    return $unpacked
}

$speaks = $false
if ((Test-Voice) -and (Test-Voice $WorldFiles $WorldVoice)) {
    Write-Host '4/4. Голоса для чтения уже установлены.' -ForegroundColor Cyan
    $speaks = $true
} elseif (-not (Test-Path $Gate)) {
    Write-Host '4/4. Голоса не установлены: рядом нет файла llb-gate.exe. Распакуйте архив ещё раз. Если файл снова пропал, его убрал антивирус.' -ForegroundColor Yellow
} else {
    $size = if (Test-Voice) { 130 } else { 530 }
    Write-Host "4/4. Скачиваю голоса для чтения, около $size МБ..." -ForegroundColor Cyan
    $site = 'https://github.com/k2-fsa/sherpa-onnx/releases/download'
    # При смене версии нужно сверить kokoro.go и supertonic.go.
    $speaks = (Install-VoicePart 'voice' "$site/tts-models/kokoro-multi-lang-v1_0.tar.bz2" $VoiceFiles) -and
        (Install-VoicePart 'voice-program' "$site/v2.0.4/sherpa-onnx-v2.0.4-win-x64-shared-MT-Release.tar.bz2" $VoiceLibraries) -and
        (Install-VoicePart 'voice-world' "$site/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2" $WorldFiles $WorldVoice)
    if (-not $speaks) { Write-Host 'Голоса установились не полностью. Остальное работает. Чтобы попробовать снова, запустите install.bat ещё раз.' -ForegroundColor Yellow }
}

Write-Host ''
if (-not $allowed) {
    Write-Host 'Модель установлена. Осталось разрешить телефону подключаться.' -ForegroundColor Yellow
    Restore-Folders
    $allowed = ((Test-PhoneAllowed) -or (Repeat-AllowPhone)) -and
        (-not (Test-Path $Gate) -or (Test-PhoneAllowed $GateRule) -or (Repeat-AllowPhone $GateRule))
}
if ($allowed) {
    Write-Host 'Готово. Теперь запустите start-ai.bat.' -ForegroundColor Green
} else {
    Write-Host 'Телефон к модели пока не подключится: нет разрешения брандмауэра.' -ForegroundColor Yellow
    Write-Host 'Его можно дать позже: запустите allow-phone.bat.' -ForegroundColor Yellow
}
