[CmdletBinding()]
param(
    [ValidateNotNullOrEmpty()][string]$ExePath = 'dist\作业统计\作业统计.exe',
    [string]$Thumbprint = '',
    [ValidateNotNullOrEmpty()][string]$Subject = 'CN=WenShu Project, O=WenShu, C=CN',
    [string]$TimestampServer = 'http://timestamp.digicert.com',
    [string]$ExportCertificate = '',
    [switch]$CreateSelfSigned,
    [switch]$TrustCurrentUser,
    [switch]$RequireTrusted
)

$ErrorActionPreference = 'Stop'

function Resolve-SigningCertificate {
    param([string]$Thumbprint, [string]$Subject, [bool]$Create)
    $now = Get-Date
    if ($Thumbprint) {
        $clean = ($Thumbprint -replace '[^0-9A-Fa-f]', '').ToUpperInvariant()
        foreach ($store in @('Cert:\CurrentUser\My', 'Cert:\LocalMachine\My')) {
            $found = Get-ChildItem -Path $store -ErrorAction SilentlyContinue |
                Where-Object { $_.Thumbprint -eq $clean -and $_.HasPrivateKey -and $_.NotAfter -gt $now } |
                Select-Object -First 1
            if ($found) { return $found }
        }
        throw "没有找到带私钥且在有效期内的签名证书：$Thumbprint"
    }
    foreach ($store in @('Cert:\CurrentUser\My', 'Cert:\LocalMachine\My')) {
        $found = Get-ChildItem -Path $store -CodeSigningCert -ErrorAction SilentlyContinue |
            Where-Object { $_.HasPrivateKey -and $_.Subject -eq $Subject -and $_.NotBefore -le $now -and $_.NotAfter -gt $now } |
            Sort-Object NotAfter -Descending | Select-Object -First 1
        if ($found) { return $found }
    }
    if (-not $Create) {
        throw "没有 $Subject 的可用代码签名证书。购买证书后用 -Thumbprint 指定；仅本机或内网测试可加 -CreateSelfSigned。"
    }
    return New-SelfSignedCertificate -Type CodeSigningCert -Subject $Subject `
        -FriendlyName 'WenShu Publisher' -KeyUsage DigitalSignature `
        -CertStoreLocation 'Cert:\CurrentUser\My' -NotAfter $now.AddYears(5) `
        -HashAlgorithm SHA256 -KeyExportPolicy Exportable
}

function Register-TrustedCertificate {
    param($Certificate)
    # 自签名证书默认不被信任；装进当前用户的根与受信任发布者，UAC 才会显示发布者名字
    $der = $Certificate.Export('Cert')
    foreach ($name in @('Root', 'TrustedPublisher')) {
        $store = New-Object System.Security.Cryptography.X509Certificates.X509Store($name, 'CurrentUser')
        $store.Open('ReadWrite')
        try {
            if (-not ($store.Certificates | Where-Object { $_.Thumbprint -eq $Certificate.Thumbprint })) {
                $store.Add([System.Security.Cryptography.X509Certificates.X509Certificate2]::new($der))
            }
        } finally {
            $store.Close()
        }
    }
}

if (-not (Test-Path -LiteralPath $ExePath -PathType Leaf)) { throw "找不到可执行文件：$ExePath" }
$exe = (Resolve-Path -LiteralPath $ExePath).ProviderPath
$cert = Resolve-SigningCertificate -Thumbprint $Thumbprint -Subject $Subject -Create $CreateSelfSigned.IsPresent

$signed = $null
if ($TimestampServer) {
    try {
        # 公共时间戳服务通常不接受自签名证书，失败时退回不带时间戳的签名
        $signed = Set-AuthenticodeSignature -LiteralPath $exe -Certificate $cert `
            -HashAlgorithm SHA256 -TimestampServer $TimestampServer -ErrorAction Stop
    } catch {
        Write-Warning "时间戳失败，改为不带时间戳签名：$($_.Exception.Message)"
    }
}
if (-not $signed) {
    $signed = Set-AuthenticodeSignature -LiteralPath $exe -Certificate $cert -HashAlgorithm SHA256 -ErrorAction Stop
}
if (-not $signed.SignerCertificate -or $signed.SignerCertificate.Thumbprint -ne $cert.Thumbprint) {
    throw '签名没有落到文件上。'
}

if ($TrustCurrentUser) { Register-TrustedCertificate -Certificate $cert }

$check = Get-AuthenticodeSignature -LiteralPath $exe
if (-not $check.SignerCertificate -or $check.SignerCertificate.Thumbprint -ne $cert.Thumbprint) {
    throw '签名写入后读回校验失败。'
}

Write-Host "签署者：$($cert.Subject)"
Write-Host "有效至：$($cert.NotAfter.ToString('yyyy-MM-dd'))"
Write-Host "证书指纹：$($cert.Thumbprint)"
Write-Host "校验状态：$($check.Status) $($check.StatusMessage)"
if ($ExportCertificate) {
    Export-Certificate -Cert $cert -FilePath $ExportCertificate -Type CERT | Out-Null
    Write-Host "已导出公钥证书：$ExportCertificate"
}
if ($check.Status -ne 'Valid') {
    $message = '签名存在，但本机不信任这张证书；其他电脑未安装该证书时仍会显示「未知发布者」。'
    if ($RequireTrusted) { throw $message }
    Write-Warning $message
}
