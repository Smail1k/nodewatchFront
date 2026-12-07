$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT') { throw 'Сборка EXE выполняется только на Windows.' }
if (-not $env:JAVA_HOME) { throw 'Для сборки укажите JAVA_HOME на JDK 21.' }
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
$jpackage = Join-Path $env:JAVA_HOME 'bin/jpackage.exe'
if (-not (Test-Path $java) -or -not (Test-Path $jpackage)) { throw 'Нужен полный JDK 21 с jpackage.' }
& $java -version
if ($LASTEXITCODE -ne 0) { throw 'Java недоступна.' }
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
Push-Location $root
try {
    & .\gradlew.bat --no-daemon clean test packageExe
    if ($LASTEXITCODE -ne 0) { throw 'Gradle не завершил сборку. Установщик не подтверждён.' }
    $installers = @(Get-ChildItem 'build/compose/binaries/main/exe/*.exe')
    if ($installers.Count -eq 0) { throw 'EXE после сборки не найден.' }
    $installers | ForEach-Object { Get-FileHash $_.FullName -Algorithm SHA256 }
    Write-Output 'EXE собран. Установка и приёмка на чистой Windows выполняются отдельно.'
} finally { Pop-Location }
