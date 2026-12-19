# 打包成 onedir 的 exe：顶层只有 作业统计Lite.exe，依赖都在 _internal 里
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$OutputEncoding = New-Object System.Text.UTF8Encoding $false

$python = if ($env:PYTHON) { $env:PYTHON } else { "python" }

# 上一次打包出来的 exe 还开着的话，PyInstaller 删不掉 dist 目录
Get-Process -Name "作业统计Lite" -ErrorAction SilentlyContinue | Stop-Process -Force

if (-not (Test-Path "assets\wenshu-lite.ico")) {
    & $python tools\make_icon.py
}

& $python -c "import PyInstaller" 2>$null
if ($LASTEXITCODE -ne 0) {
    Write-Host "安装 PyInstaller..."
    & $python -m pip install --disable-pip-version-check pyinstaller
}

& $python -m PyInstaller --noconfirm --clean "作业统计Lite.spec"
if ($LASTEXITCODE -ne 0) { throw "PyInstaller 打包失败" }

$exe = Join-Path $root "dist\作业统计Lite\作业统计Lite.exe"
if (-not (Test-Path $exe)) { throw "没有找到生成的 exe：$exe" }

# 打包后立刻自检：依赖、zbar、二维码识别链路、数据库都要能跑
# 窗口子系统的 exe 用 Start-Process 才能拿到退出码
$report = Join-Path $root "dist\selftest.txt"
$proc = Start-Process -FilePath $exe -ArgumentList @("--self-test", "--report", $report) `
    -Wait -PassThru -WindowStyle Hidden
if ($proc.ExitCode -ne 0) {
    if (Test-Path $report) { Write-Host (Get-Content $report -Encoding UTF8 -Raw) }
    throw "打包产物自检失败（exit $($proc.ExitCode)），详见 $report"
}
Write-Host "自检通过：dist\selftest.txt"

$zip = Join-Path $root "dist\作业统计Lite-1.9.0-win64.zip"
if (Test-Path $zip) { Remove-Item $zip -Force }
Compress-Archive -Path (Join-Path $root "dist\作业统计Lite") -DestinationPath $zip -CompressionLevel Optimal

$folder = [math]::Round((Get-ChildItem (Join-Path $root "dist\作业统计Lite") -Recurse -File |
    Measure-Object Length -Sum).Sum / 1MB, 1)
$zipSize = [math]::Round((Get-Item $zip).Length / 1MB, 1)
Write-Host ""
Write-Host "打包完成："
Write-Host "  $exe"
Write-Host "  $zip"
Write-Host "  解压后约 $folder MB，压缩包 $zipSize MB"
