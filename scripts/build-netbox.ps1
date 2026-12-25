param(
    [switch]$ForceDownload,
    [string]$EasyTierTag = ''
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$RootDir = Split-Path -Parent $PSScriptRoot
$GradleDir = Join-Path $RootDir 'composeApp'
$DistDir = Join-Path $RootDir 'dist'
$CacheDir = Join-Path $DistDir 'cache'
$StageDir = Join-Path $DistDir 'stage-dashboard'
$AssetsDir = Join-Path $GradleDir 'src\androidMain\assets'
$JniLibsDir = Join-Path $GradleDir 'src\androidMain\jniLibs\arm64-v8a'
$AppLibsDir = Join-Path $GradleDir 'libs'
$OutZip = Join-Path $AssetsDir 'dashboard.zip'

New-Item -ItemType Directory -Force -Path $CacheDir | Out-Null

function Reuse-OrCopyCache {
    param([string]$FileName)
    $dst = Join-Path $CacheDir $FileName
    if ((Test-Path $dst) -and -not $ForceDownload) {
        Write-Host "  [cache] $dst"
        return $true
    }
    return $false
}

function Download-File {
    param([string]$Url, [string]$DestPath)
    Write-Host "  [download] $Url"
    & curl.exe -fSL --retry 3 -o $DestPath $Url
    if ($LASTEXITCODE -ne 0) { throw "Failed to download $Url (exit $LASTEXITCODE)" }
}

function Resolve-LatestTag {
    param([string]$Repo)
    $effective = & curl.exe -fsSLI -o NUL -w '%{url_effective}' "https://github.com/$Repo/releases/latest"
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($effective)) {
        throw "Failed to resolve latest release tag for $Repo"
    }
    return ($effective.TrimEnd('/') -split '/')[-1]
}

function Copy-DirFlattened {
    param([string]$SrcDir, [string]$DestDir)
    New-Item -ItemType Directory -Force -Path $DestDir | Out-Null
    $actualSrc = $SrcDir
    if (-not (Test-Path (Join-Path $actualSrc 'index.html'))) {
        $sub = Get-ChildItem -Directory $actualSrc | Select-Object -First 1
        if ($sub -and (Test-Path (Join-Path $sub.FullName 'index.html'))) { $actualSrc = $sub.FullName }
    }
    if (-not (Test-Path (Join-Path $actualSrc 'index.html'))) { throw "index.html not found in $SrcDir" }
    Copy-Item -Path (Join-Path $actualSrc '*') -Destination $DestDir -Recurse -Force
}

Write-Host "=== Step 1: Cache Android arm64 cores, GEO, Zashboard & hev-socks5-tunnel ==="

$mihomoBin = Join-Path $CacheDir 'mihomo'
$yqBin = Join-Path $CacheDir 'yq'
$zashZip = Join-Path $CacheDir 'zashboard-dist.zip'
$etCoreBin = Join-Path $CacheDir 'easytier-core'
$etCliBin = Join-Path $CacheDir 'easytier-cli'
$hevAar = Join-Path $CacheDir 'hev-socks5-tunnel.aar'
$GeoCacheDir = Join-Path $CacheDir 'geo'
New-Item -ItemType Directory -Force -Path $GeoCacheDir | Out-Null
$GeoFiles = @('geoip.metadb', 'geosite.dat', 'geoip.dat', 'country.mmdb')

if (-not (Reuse-OrCopyCache 'mihomo')) {
    $tag = Resolve-LatestTag 'MetaCubeX/mihomo'
    $gz = Join-Path $CacheDir "mihomo-android-arm64-v8-$tag.gz"
    Download-File "https://github.com/MetaCubeX/mihomo/releases/download/$tag/mihomo-android-arm64-v8-$tag.gz" $gz
    $inS = [System.IO.File]::OpenRead($gz)
    $gzS = New-Object System.IO.Compression.GZipStream($inS, [System.IO.Compression.CompressionMode]::Decompress)
    $outS = [System.IO.File]::Create($mihomoBin)
    try { $gzS.CopyTo($outS) } finally { $outS.Dispose(); $gzS.Dispose(); $inS.Dispose() }
}

if (-not (Reuse-OrCopyCache 'yq')) {
    $tag = Resolve-LatestTag 'mikefarah/yq'
    Download-File "https://github.com/mikefarah/yq/releases/download/$tag/yq_linux_arm64" $yqBin
}

if (-not (Reuse-OrCopyCache 'zashboard-dist.zip')) {
    $tag = Resolve-LatestTag 'Zephyruso/zashboard'
    Download-File "https://github.com/Zephyruso/zashboard/releases/download/$tag/dist.zip" $zashZip
}

if ($ForceDownload -or -not (Test-Path $etCoreBin) -or -not (Test-Path $etCliBin)) {
    $tag = if ($EasyTierTag) { $EasyTierTag } else { Resolve-LatestTag 'EasyTier/EasyTier' }
    $etZip = Join-Path $CacheDir "easytier-linux-aarch64-$tag.zip"
    Download-File "https://github.com/EasyTier/EasyTier/releases/download/$tag/easytier-linux-aarch64-$tag.zip" $etZip
    $zip = [System.IO.Compression.ZipFile]::OpenRead($etZip)
    try {
        $coreEntry = $zip.Entries | Where-Object { $_.Name -eq 'easytier-core' } | Select-Object -First 1
        $cliEntry = $zip.Entries | Where-Object { $_.Name -eq 'easytier-cli' } | Select-Object -First 1
        if (-not $coreEntry -or -not $cliEntry) { throw "easytier-core/easytier-cli not found in $etZip" }
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($coreEntry, $etCoreBin, $true)
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($cliEntry, $etCliBin, $true)
    } finally { $zip.Dispose() }
}

if (-not (Reuse-OrCopyCache 'hev-socks5-tunnel.aar')) {
    $tag = Resolve-LatestTag 'heiher/hev-socks5-tunnel'
    Download-File "https://github.com/heiher/hev-socks5-tunnel/releases/download/$tag/hev-socks5-tunnel.aar" $hevAar
}

foreach ($gf in $GeoFiles) {
    $gDst = Join-Path $GeoCacheDir $gf
    if ((Test-Path $gDst) -and -not $ForceDownload) {
        Write-Host "  [cache] $gDst"
    } else {
        Download-File "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/$gf" $gDst
    }
}

Write-Host "=== Step 2: Stage Zashboard offline bundle ==="
New-Item -ItemType Directory -Force -Path $StageDir | Out-Null
$tmpZash = Join-Path $DistDir '_tmp_zash'
New-Item -ItemType Directory -Force -Path $tmpZash | Out-Null
[System.IO.Compression.ZipFile]::ExtractToDirectory($zashZip, $tmpZash)
Copy-DirFlattened -SrcDir $tmpZash -DestDir (Join-Path $StageDir 'dashboard')

New-Item -ItemType Directory -Force -Path $AssetsDir | Out-Null
if (Test-Path $OutZip) { Remove-Item -Force $OutZip }
$outStream = [System.IO.File]::Create($OutZip)
$archive = New-Object System.IO.Compression.ZipArchive($outStream, [System.IO.Compression.ZipArchiveMode]::Create, $false)
try {
    Get-ChildItem -Recurse -File $StageDir | ForEach-Object {
        $rel = $_.FullName.Substring($StageDir.Length + 1).Replace('\', '/')
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $_.FullName, $rel, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
} finally { $archive.Dispose(); $outStream.Dispose() }

Write-Host "=== Step 3: Stage Android jniLibs & hev-socks5-tunnel.aar ==="
New-Item -ItemType Directory -Force -Path $JniLibsDir | Out-Null
New-Item -ItemType Directory -Force -Path $AppLibsDir | Out-Null
Copy-Item -Path $mihomoBin -Destination (Join-Path $JniLibsDir 'libmihomo.so') -Force
Copy-Item -Path $etCoreBin -Destination (Join-Path $JniLibsDir 'libeasytier.so') -Force
Copy-Item -Path $etCliBin -Destination (Join-Path $JniLibsDir 'libeasytier_cli.so') -Force
Copy-Item -Path $yqBin -Destination (Join-Path $JniLibsDir 'libyq.so') -Force
Copy-Item -Path $hevAar -Destination (Join-Path $AppLibsDir 'hev-socks5-tunnel.aar') -Force

foreach ($gf in $GeoFiles) {
    Copy-Item -Path (Join-Path $GeoCacheDir $gf) -Destination (Join-Path $AssetsDir $gf) -Force
}

Write-Host "=== Done. Next: ./gradlew :composeApp:assembleRelease (Android) / open iosApp in Xcode (iOS) ==="
