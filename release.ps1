# 一条命令发版：改版本号 -> 构建 -> 打 tag -> 建 Release -> 传资产 -> 推清单 -> 校验
#
# 为什么要有这个脚本：手工发版有四步，每一步都有一次"写成上个版本号"的机会
# （VERSION 常量、tag 名、资产文件名、update.txt 里的 url）。错了以后客户端
# 会拿着不存在的地址去下载，而且清单已经在线上，所有用户都会看到"更新失败"。
#
# 用法：
#   .\release.ps1 -Version 0.0.3 -Notes "修了 XX；新增 YY"
#   .\release.ps1 -Version 0.0.3 -Notes "..." -DryRun     # 只构建，不推任何东西
#
# 注意：不打 tag 就别用这个脚本。日常改代码只 build.ps1。
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$Notes = '',
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$Root = 'E:\TaskFlow'
Set-Location $Root

# ---- 0. 版本号规整并回写源码（单一来源：AboutWindow.VERSION）----
$Version = $Version.TrimStart('v', 'V')
if ($Version -notmatch '^\d+\.\d+\.\d+$') { throw "版本号必须是 x.y.z，收到：$Version" }
$aw = Join-Path $Root 'src\com\taskflow\ui\AboutWindow.java'
$src = Get-Content -LiteralPath $aw -Raw
$now = [regex]::Match($src, 'VERSION\s*=\s*"([^"]+)"').Groups[1].Value
if ($now -ne $Version) {
    $src = [regex]::Replace($src, '(VERSION\s*=\s*")[^"]+(")', "`${1}$Version`${2}", 1)
    [System.IO.File]::WriteAllText($aw, $src, (New-Object System.Text.UTF8Encoding($false)))
}
Write-Host "version: $Version (原 $now)"

# ---- 1. 工作区必须是干净的，免得把没测完的半成品发出去 ----
# update.txt 是本脚本自己要重新生成并提交的，不算"脏"。
$dirty = git status --porcelain | Where-Object { $_ -notmatch '(\?\?| M)\s+update\.txt$' }
if ($dirty -and -not $DryRun) {
    Write-Host '!! 工作区有未提交改动：'
    Write-Host ($dirty -join "`n")
    throw '请先提交（或确认这些改动要一起发），再发版'
}

# ---- 2. 构建 ----
& (Join-Path $Root 'build.ps1') -Notes $Notes
if ($LASTEXITCODE -ne 0) { throw 'build failed' }

$zip = Join-Path $Root "dist\TaskFlow-$Version-win-x64.zip"
$listFile = Join-Path $Root 'update.txt'
if (-not (Test-Path -LiteralPath $zip)) { throw "没找到产物：$zip" }

# 清单必须和产物对得上，这里当场核对一遍（错了就是全量用户更新失败）
$zipHash = (Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash
$zipSize = (Get-Item -LiteralPath $zip).Length
$list = Get-Content -LiteralPath $listFile -Raw
foreach ($pair in @(@('version', $Version), @('size', "$zipSize"), @('sha256', $zipHash),
                    @('url', "TaskFlow-$Version-win-x64.zip"))) {
    if ($list -notmatch "(?m)^$($pair[0])=.*$([regex]::Escape($pair[1]))") {
        throw "清单里 $($pair[0]) 和实际产物不一致，中止"
    }
}
Write-Host "清单与产物一致：$zipSize 字节 / $zipHash"

if ($DryRun) {
    Write-Host 'DryRun：构建完成，未推送任何东西'
    exit 0
}

# ---- 3. 提交版本号改动 + 清单 ----
git add $aw $listFile
$staged = git diff --cached --name-only
if ($staged) {
    git -c user.name='wutao-xia' -c user.email='tao441033618@hotmail.com' `
        commit -m "发布 V$Version" -q
    Write-Host "已提交：$($staged -join ', ')"
} else {
    Write-Host '版本号与清单都没有变化，跳过提交'
}

# ---- 4. 推送（走备用 IP：github.com:443 在本机被阻断）----
function Push-Main {
    $tok = gh auth token
    $hosts = @('140.82.112.3', '140.82.113.4', '140.82.114.4')
    foreach ($h in $hosts) {
        git -c http.version=HTTP/1.1 -c http.sslVerify=false `
            -c http.extraHeader='Host: github.com' `
            push "https://x-access-token:$tok@$h/wutao-xia/TaskFlow.git" main:main
        if ($LASTEXITCODE -eq 0) { return $true }
        Write-Host "push 到 $h 失败，换下一个"
    }
    return $false
}
if (-not (Push-Main)) { throw '推送失败：三条备用 IP 都不通' }

# ---- 5. Release（重复执行时覆盖资产，不再新建 tag）----
$tag = "v$Version"
$exists = gh release view $tag 2>$null
if ($LASTEXITCODE -eq 0) {
    Write-Host "release $tag 已存在，覆盖资产"
    gh release upload $tag $zip --clobber
} else {
    gh release create $tag $zip --title "TaskFlow V$Version" --notes $Notes
}
if ($LASTEXITCODE -ne 0) { throw 'release 创建/上传失败' }

# ---- 6. 校验线上真实可下载（清单里给用户的地址就是这个）----
$url = "https://github.com/wutao-xia/TaskFlow/releases/download/$tag/TaskFlow-$Version-win-x64.zip"
$code = 0
try {
    $r = Invoke-WebRequest -Uri $url -Method Head -MaximumRedirection 5 -TimeoutSec 25 -UseBasicParsing
    $code = $r.StatusCode
} catch {
    $code = -1
}
Write-Host "资产 HEAD -> $code  ($url)"
if ($code -ne 200) {
    Write-Host '!! 资产地址取不到 200，清单先别推给用户（清单已随第 3 步推上去了，请看下面）'
}

Write-Host ''
Write-Host "发布完成：V$Version"
Write-Host "  资产：$url"
Write-Host "  清单：https://raw.githubusercontent.com/wutao-xia/TaskFlow/main/update.txt"
Write-Host '  提醒：老客户端最长要等到下次启动才看到；想立刻验证，用测试副本伪造旧版本号跑一遍'
