[CmdletBinding()]
param(
    [ValidateNotNullOrEmpty()][string]$DistPath = 'dist',
    [ValidateNotNullOrEmpty()][string]$WorkPath = 'build',
    [switch]$InstallDependencies,
    [switch]$CheckOnly,
    [string]$SignThumbprint = '',
    [ValidateNotNullOrEmpty()][string]$SignSubject = 'CN=WenShu Project, O=WenShu, C=CN',
    [string]$TimestampServer = 'http://timestamp.digicert.com',
    [switch]$NoSign
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$python = Join-Path $root '.venv\Scripts\python.exe'
$name = '作业统计'

# 发布环境的完整版本集；避免可选包改变 Qt、OpenCV 等 hook 的分析结果。
$pins = (@'
altgraph==0.17.5 certifi==2026.11.20 cffi==2.1.1 charset-normalizer==3.5.3 colorama==0.4.6
cryptography==51.0.1 darkdetect==0.8.0 et_xmlfile==2.0.0 idna==3.22 numpy==2.5.5
opencv-python-headless==5.1.0.95 openpyxl==3.1.5 packaging==26.4 pefile==2024.8.26 pip==26.3.1
pycparser==3.12 pyinstaller==6.22.3 pyinstaller-hooks-contrib==2026.11 pypinyin==0.55.0
PyQt-Fluent-Widgets==1.11.3 PyQt5==5.15.11 PyQt5-Frameless-Window==0.8.2 PyQt5-Qt5==5.15.2 PyQt5_sip==12.20.1
pywin32==312 pywin32-ctypes==0.2.3 pyzbar==0.1.9 qrcode==8.2 requests==2.34.2 setuptools==84.2.1 urllib3==2.8.0
'@) -split '\s+'

if (-not (Test-Path -LiteralPath $python -PathType Leaf)) {
    throw '缺少项目 .venv，请按 README 打包小节创建，不使用系统 Python 打包。'
}
if ($CheckOnly -and $InstallDependencies) { throw '-CheckOnly 不安装依赖，请不要与 -InstallDependencies 联用。' }

Push-Location -LiteralPath $root
try {
    $dist = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($DistPath)
    $work = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($WorkPath)
    $distPrefix = $dist.TrimEnd('\') + '\'
    $workPrefix = $work.TrimEnd('\') + '\'
    if ($distPrefix.StartsWith($workPrefix, [StringComparison]::OrdinalIgnoreCase) -or
        $workPrefix.StartsWith($distPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'DistPath、WorkPath 应是两个不互相包含的独立目录。'
    }
    foreach ($folder in @('assets', 'docs')) {
        $sourcePrefix = (Join-Path $root $folder) + '\'
        if ($distPrefix.StartsWith($sourcePrefix, [StringComparison]::OrdinalIgnoreCase) -or
            $workPrefix.StartsWith($sourcePrefix, [StringComparison]::OrdinalIgnoreCase)) {
            throw "输出目录不能放在待收集的 $folder 中。"
        }
    }
    foreach ($path in @($dist, $work)) {
        if ((Test-Path -LiteralPath $path) -and
            (-not (Test-Path -LiteralPath $path -PathType Container) -or (Get-ChildItem -LiteralPath $path -Force | Select-Object -First 1))) {
            throw "不会覆盖非空目录或文件：$path。请指定新的 -DistPath 和 -WorkPath。"
        }
    }

    & $python -I -B -c "import sys, sysconfig; print(sys.version, sysconfig.get_platform()); sys.exit(0 if sys.prefix != sys.base_prefix and sys.version_info[:2] == (3, 12) and sysconfig.get_platform() == 'win-amd64' else 1)"
    if ($LASTEXITCODE -ne 0) { throw '发布构建需要 Windows x64 CPython 3.12 的项目 .venv。' }
    if ($InstallDependencies) {
        & $python -I -m pip --disable-pip-version-check install --only-binary=:all: -r requirements.txt @pins
        if ($LASTEXITCODE -ne 0) { throw '安装锁定的 wheel 失败，未开始构建。' }
    }
    $installed = @(& $python -I -B -m pip --disable-pip-version-check freeze --all)
    if ($LASTEXITCODE -ne 0) { throw '无法读取 .venv 中的包版本。' }
    $difference = Compare-Object $pins $installed
    if ($difference) {
        throw "发布环境不一致（<= 需要，=> 已装）。请用干净的 .venv 和 -InstallDependencies。`n$($difference | Out-String)"
    }
    & $python -I -B -c "from pyzbar.pyzbar import decode; import cv2, openpyxl; from PyQt5.QtMultimedia import QCameraInfo; from PyQt5.QtPrintSupport import QPrinter"
    if ($LASTEXITCODE -ne 0) { throw '二维码 DLL、OpenCV、Excel 或 Qt 摄像头/打印依赖未能加载。' }
    if ($CheckOnly) {
        $certCount = 0
        foreach ($store in @('Cert:\CurrentUser\My', 'Cert:\LocalMachine\My')) {
            $certCount += @(Get-ChildItem -Path $store -CodeSigningCert -ErrorAction SilentlyContinue |
                Where-Object { $_.HasPrivateKey -and $_.Subject -eq $SignSubject -and $_.NotAfter -gt (Get-Date) }).Count
        }
        Write-Host "预检通过，未构建。DistPath: $dist；WorkPath: $work；签名证书: $certCount 张（$SignSubject）"
        return
    }

    $previousCache = $env:PYINSTALLER_CONFIG_DIR
    try {
        $env:PYINSTALLER_CONFIG_DIR = $work
        & $python -I -m PyInstaller --distpath $dist --workpath $work "$name.spec"
        if ($LASTEXITCODE -ne 0) { throw "PyInstaller 失败（$LASTEXITCODE），不生成 ZIP。" }
    } finally {
        $env:PYINSTALLER_CONFIG_DIR = $previousCache
    }

    $bundle = Join-Path $dist $name
    $internal = Join-Path $bundle '_internal'
    foreach ($relative in @(
        'pyzbar\libzbar-64.dll', 'pyzbar\libiconv.dll', 'MSVCR120.dll', 'cv2\cv2.pyd',
        'PyQt5\Qt5\plugins\platforms\qwindows.dll', 'PyQt5\Qt5\plugins\printsupport\windowsprintersupport.dll',
        'PyQt5\QtMultimedia.pyd', 'PyQt5\Qt5\plugins\mediaservice\dsengine.dll', 'PyQt5\Qt5\plugins\mediaservice\wmfengine.dll',
        'assets\wenshu.ico', 'assets\wenshu.png', 'docs\server-docs.html'
    )) {
        if (-not (Test-Path -LiteralPath (Join-Path $internal $relative) -PathType Leaf)) { throw "发布目录缺少 $relative，不生成 ZIP。" }
    }
    if (-not (Get-ChildItem -LiteralPath (Join-Path $internal 'cv2') -Filter 'opencv_videoio_ffmpeg*_64.dll' -File)) {
        throw '发布目录缺少 OpenCV videoio DLL，不生成 ZIP。'
    }
    $version = (Get-Item -LiteralPath (Join-Path $bundle "$name.exe")).VersionInfo.ProductVersion
    if ($version -notmatch '^\d+(\.\d+){1,3}$') { throw "exe 产品版本无效：$version" }
    $exePath = Join-Path $bundle "$name.exe"
    if ($NoSign) {
        $signInfo = '未签名（-NoSign）'
        Write-Warning '已跳过代码签名（-NoSign）：产物会提示「未知发布者」。'
    } else {
        # 签名必须早于压缩，ZIP 里的 exe 才是签过的那份
        $signArgs = @{ ExePath = $exePath; Subject = $SignSubject; TimestampServer = $TimestampServer }
        if ($SignThumbprint) { $signArgs.Thumbprint = $SignThumbprint }
        & (Join-Path $PSScriptRoot 'sign_exe.ps1') @signArgs
        $signature = Get-AuthenticodeSignature -LiteralPath $exePath
        if (-not $signature.SignerCertificate) { throw 'exe 未签名，不生成 ZIP。' }
        $signInfo = "$($signature.SignerCertificate.Subject) / $($signature.Status)"
    }
    $zip = Join-Path $dist "$name-$version-win64.zip"
    $partial = "$zip.partial"
    & $python -I -m zipfile -c $partial $bundle
    if ($LASTEXITCODE -ne 0) { throw "压缩失败（$LASTEXITCODE），未发布 ZIP。" }
    [IO.File]::Move($partial, $zip)
    Write-Host "onedir: $bundle`nZIP: $zip`nSHA256: $((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash)`n签名: $signInfo"
} finally {
    Pop-Location
}
