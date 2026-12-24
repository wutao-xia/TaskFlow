# Build TaskFlow: compile -> jar -> jlink runtime -> jpackage exe
# Requires: JDK 21 at $Jdk (adjust below if your path differs)
$ErrorActionPreference = 'Stop'

$Root = $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($Root)) { throw 'cannot resolve script directory' }
$Root = [System.IO.Path]::GetFullPath($Root)
if ($Root -match '^[A-Za-z]:\\?$') { throw "refusing to use a drive root as project root: $Root" }

$Jdk     = 'D:\Program Files\Java\jdk-21'
$Lib     = Join-Path $Root 'lib'
$Src     = Join-Path $Root 'src'
$Res     = Join-Path $Root 'resources'
$Build   = Join-Path $Root 'build'
$Classes = Join-Path $Build 'classes'
$App     = Join-Path $Build 'app'
$Runtime = Join-Path $Build 'runtime'
$Dist    = Join-Path $Root 'dist'

if (-not (Test-Path (Join-Path $Jdk 'bin\javac.exe'))) {
    throw "JDK not found: $Jdk"
}
foreach ($p in @($Lib, $Src, $Res)) {
    if (-not (Test-Path -LiteralPath $p)) { throw "missing required directory: $p" }
}

# 只在项目目录内部删除，且拒绝空值 / 盘符根 / 项目根本身
function Remove-SafeDir([string]$Path, [string]$Name) {
    if ([string]::IsNullOrWhiteSpace($Path)) { throw "$Name path is empty" }
    $full = [System.IO.Path]::GetFullPath($Path)
    if ($full -match '^[A-Za-z]:\\?$') { throw "$Name is a drive root: $full" }
    if ($full -eq $Root) { throw "$Name is the project root" }
    if (-not $full.StartsWith($Root + [System.IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw "$Name escapes project directory: $full"
    }
    if (Test-Path -LiteralPath $full) { Remove-Item -LiteralPath $full -Recurse -Force }
}

Write-Host '[1/5] compile'
Remove-SafeDir $Classes 'classes'
New-Item -ItemType Directory -Force -Path $Classes | Out-Null
$srcs = Get-ChildItem $Src -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "$Jdk\bin\javac.exe" -encoding UTF-8 -d $Classes -cp "$Lib\*" $srcs
if ($LASTEXITCODE -ne 0) { throw 'compile failed' }

Write-Host '[2/5] copy resources'
Copy-Item "$Res\*" $Classes -Recurse -Force

Write-Host '[3/5] package jar'
Remove-SafeDir $App 'app'
New-Item -ItemType Directory -Force -Path $App | Out-Null
& "$Jdk\bin\jar.exe" --create --file "$App\taskflow.jar" -C $Classes .
Copy-Item "$Lib\*.jar" $App

Write-Host '[4/5] jlink runtime (trimmed)'
Remove-SafeDir $Runtime 'runtime'
& "$Jdk\bin\jlink.exe" --module-path "$Jdk\jmods" `
    --add-modules java.base,java.desktop,java.logging,java.management,java.naming,java.sql,java.xml,jdk.unsupported `
    --output $Runtime --strip-debug --compress zip-6 --no-header-files --no-man-pages
if ($LASTEXITCODE -ne 0) { throw 'jlink failed' }

Write-Host '[5/5] jpackage app-image'
Remove-SafeDir $Dist 'dist'
& "$Jdk\bin\jpackage.exe" --type app-image --name TaskFlow --app-version 1.0.0 `
    --input $App --main-jar taskflow.jar --main-class com.taskflow.Launcher `
    --runtime-image $Runtime --dest $Dist `
    --java-options '-Dfile.encoding=UTF-8' --java-options '-Xmx384m'
if ($LASTEXITCODE -ne 0) { throw 'jpackage failed' }

$size = [math]::Round((Get-ChildItem "$Dist\TaskFlow" -Recurse -File | Measure-Object Length -Sum).Sum / 1MB, 1)
Write-Host ''
Write-Host "DONE -> $Dist\TaskFlow\TaskFlow.exe  (total $size MB, runtime bundled)"
