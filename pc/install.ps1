# Ставит Ollama и языковую модель в папку, где лежит этот файл.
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
    try { $drive = [IO.DriveInfo]::new($Root); $free = $drive.AvailableFreeSpace } catch { return }
    if ($free -lt $need) {
        $text = 'На диске {0} свободно {1:0.0} ГБ, а нужно {2:0.0} ГБ.' -f $drive.Name, ($free / 1GB), ($need / 1GB)
        Stop-WithMessage "$text`nОсвободите место или перенесите папку AI на другой диск и запустите install.bat там."
    }
}
Assert-GoodFolder

Write-Host '1/3. Разрешаю телефону подключаться к этому компьютеру.' -ForegroundColor Cyan
$allowed = Allow-Phone
Use-FoldersHere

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
