# Build TaskFlow: compile -> jar -> jlink runtime -> jpackage exe
# Requires: JDK 21 at $Jdk (adjust below if your path differs)
# Usage: .\build.ps1 [-Notes "这次改了什么"]   # -Notes 会写进 update.txt，客户端直接显示
param([string]$Notes = '')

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

# 版本号单一来源：AboutWindow.VERSION。jpackage 的 --app-version 必须和它一致，
# 否则更新检查比的是 jpackage 注入的版本，界面显示的是常量，两边打架。
$Version = '0.0.0'
$about = Join-Path $Src 'com\taskflow\ui\AboutWindow.java'
if (Test-Path -LiteralPath $about) {
    $m = [regex]::Match((Get-Content -LiteralPath $about -Raw), 'VERSION\s*=\s*"([^"]+)"')
    if ($m.Success) { $Version = $m.Groups[1].Value }
}
Write-Host "version: $Version"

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
# jdk.crypto.ec 必须显式带上：几乎所有 HTTPS 服务端都走 ECDHE，缺了这个模块
# 打包后的程序连 TLS 握手都过不去（命令行用完整 JDK 却是好的，很容易查错方向）。
# java.net.http 是自动更新检查用的。
& "$Jdk\bin\jlink.exe" --module-path "$Jdk\jmods" `
    --add-modules java.base,java.desktop,java.logging,java.management,java.naming,java.sql,java.xml,java.net.http,jdk.crypto.ec,jdk.unsupported `
    --output $Runtime --strip-debug --compress zip-6 --no-header-files --no-man-pages
if ($LASTEXITCODE -ne 0) { throw 'jlink failed' }

Write-Host '[5/5] jpackage app-image'
Remove-SafeDir $Dist 'dist'
& "$Jdk\bin\jpackage.exe" --type app-image --name TaskFlow --app-version $Version `
    --input $App --main-jar taskflow.jar --main-class com.taskflow.Launcher `
    --runtime-image $Runtime --dest $Dist `
    --java-options '-Dfile.encoding=UTF-8' --java-options '-Xmx384m'
if ($LASTEXITCODE -ne 0) { throw 'jpackage failed' }

# 许可证随包走：jpackage 的 --license-file 只对安装包（exe/msi）生效，app-image 会直接报错，
# 所以这里是打包后手工放进根目录。绿色版用户解压就能看到这两个文件。
$distApp = Join-Path $Dist 'TaskFlow'
Copy-Item -LiteralPath (Join-Path $Root 'LICENSE') -Destination (Join-Path $distApp 'LICENSE.txt') -Force
Copy-Item -LiteralPath (Join-Path $Root 'NOTICE') -Destination (Join-Path $distApp 'NOTICE.txt') -Force

# 更新包：根目录直接是 app-image 的内容（TaskFlow.exe / app / runtime），
# 客户端下载后解压即可整体替换目录。别打成 "TaskFlow\xxx" 套一层，替换脚本按根判断。
$Zip = Join-Path $Dist "TaskFlow-$Version-win-x64.zip"
Write-Host '[zip] package update archive'
Compress-Archive -Path "$Dist\TaskFlow\*" -DestinationPath $Zip -CompressionLevel Optimal -Force
$hash = (Get-FileHash -LiteralPath $Zip -Algorithm SHA256).Hash
$zipMb = [math]::Round((Get-Item -LiteralPath $Zip).Length / 1MB, 1)

$size = [math]::Round((Get-ChildItem "$Dist\TaskFlow" -Recurse -File | Measure-Object Length -Sum).Sum / 1MB, 1)
Write-Host ''
Write-Host "DONE -> $Dist\TaskFlow\TaskFlow.exe  (total $size MB, runtime bundled)"
Write-Host "ZIP  -> $Zip  ($zipMb MB)"
Write-Host "SHA256 $hash"

# 版本清单：客户端优先读这个文件（jsDelivr / raw，无限流）。
# 提交到仓库根目录并推到 main，客户端就能查到；GitHub API 只作兜底。
# notes 必须单行：Properties 格式里值不能跨行，换行会被当成新条目。
$upd = Join-Path $Root 'update.txt'
$notesLine = ($Notes -replace "`r?`n", ' / ') -replace '=', '-'
# 发布时间：客户端的"发现新版本"里直接显示这个，用户据此判断要不要现在装。
# 用 ISO 格式带时区，客户端会转成本机时区显示。
$dateLine = (Get-Date).ToString('yyyy-MM-ddTHH:mm:sszzz')
$lines = @(
    "version=$Version",
    "date=$dateLine",
    "size=$((Get-Item -LiteralPath $Zip).Length)",
    "sha256=$hash",
    "url=https://github.com/wutao-xia/TaskFlow/releases/download/v$Version/TaskFlow-$Version-win-x64.zip",
    "notes=$notesLine"
)
[System.IO.File]::WriteAllLines($upd, $lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "LIST -> $upd"
Write-Host ''
Write-Host '下一步：gh release create v' + $Version + ' 上传 zip，然后 git add update.txt && push'
