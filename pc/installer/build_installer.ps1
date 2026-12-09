param(
    [string]$VlcDir = "C:\Program Files\VideoLAN\VLC",
    [string]$Version = "1.2.0",
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"

$InstallerDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$PcDir = Split-Path -Parent $InstallerDir
$StagingDir = Join-Path $InstallerDir "staging"
$OutputDir = Join-Path $InstallerDir "output"

# Ensure Cargo is available in PATH if installed via rustup
$CargoBin = Join-Path $env:USERPROFILE ".cargo\bin"
if ((Test-Path $CargoBin) -and ($env:PATH -notlike "*$CargoBin*")) {
    $env:PATH = "$CargoBin;$env:PATH"
}

if (-not (Test-Path (Join-Path $VlcDir "libvlc.dll"))) {
    throw "No se encontró libvlc.dll en '$VlcDir'. Instala VLC Media Player 64-bit o pasa -VlcDir."
}

if (-not $SkipBuild) {
    Write-Host "==> Compilando LumenIPTV v$Version (release)..." -ForegroundColor Cyan
    Push-Location $PcDir
    try {
        cargo test
        if ($LASTEXITCODE -ne 0) { throw "cargo test falló." }
        cargo build --release
        if ($LASTEXITCODE -ne 0) { throw "cargo build --release falló." }
    }
    finally {
        Pop-Location
    }
}

$ReleaseExe = Join-Path $PcDir "target\release\lumen-iptv.exe"
if (-not (Test-Path $ReleaseExe)) {
    throw "No se encontró el ejecutable en '$ReleaseExe'."
}

Write-Host "==> Preparando carpeta staging con runtime LibVLC filtrado..." -ForegroundColor Cyan
if (Test-Path $StagingDir) {
    Remove-Item -Recurse -Force $StagingDir
}
New-Item -ItemType Directory -Path $StagingDir | Out-Null
$StagingVlc = Join-Path $StagingDir "vlc"
$StagingPlugins = Join-Path $StagingVlc "plugins"
New-Item -ItemType Directory -Path $StagingPlugins | Out-Null

Copy-Item $ReleaseExe (Join-Path $StagingDir "lumen-iptv.exe") -Force
Copy-Item (Join-Path $VlcDir "libvlc.dll") $StagingVlc -Force
Copy-Item (Join-Path $VlcDir "libvlccore.dll") $StagingVlc -Force

# Categorías de plugins necesarias para IPTV (HTTP/HTTPS/HLS/DASH/RTSP, decodificación, audio, subtítulos)
$PluginDirs = @(
    "access",
    "audio_filter",
    "audio_mixer",
    "audio_output",
    "codec",
    "demux",
    "logger",
    "meta_engine",
    "misc",
    "packetizer",
    "spu",
    "stream_extractor",
    "stream_filter",
    "text_renderer",
    "video_chroma",
    "video_filter"
)

$SrcPlugins = Join-Path $VlcDir "plugins"
foreach ($dir in $PluginDirs) {
    $src = Join-Path $SrcPlugins $dir
    if (Test-Path $src) {
        Copy-Item $src (Join-Path $StagingPlugins $dir) -Recurse -Force
    }
}

# De video_output solo necesitamos libvmem_plugin.dll (el vídeo se renderiza vía callbacks RGBA)
$VoutDst = Join-Path $StagingPlugins "video_output"
New-Item -ItemType Directory -Path $VoutDst | Out-Null
$VmemDll = Join-Path $SrcPlugins "video_output\libvmem_plugin.dll"
if (Test-Path $VmemDll) {
    Copy-Item $VmemDll $VoutDst -Force
}

# Generar caché de plugins (plugins.dat) si está disponible vlc-cache-gen.exe
$CacheGen = Join-Path $VlcDir "vlc-cache-gen.exe"
if (Test-Path $CacheGen) {
    Write-Host "==> Generando plugins.dat con vlc-cache-gen..." -ForegroundColor Cyan
    & $CacheGen $StagingPlugins
}

$VlcBytes = (Get-ChildItem $StagingVlc -Recurse -File | Measure-Object -Property Length -Sum).Sum
$VlcMB = [math]::Round($VlcBytes / 1MB, 1)
Write-Host "    Runtime LibVLC filtrado: $VlcMB MB" -ForegroundColor Gray

# Buscar ISCC.exe (Inno Setup 6)
$IsccCandidates = @(
    (Get-Command iscc -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -ErrorAction SilentlyContinue),
    (Join-Path $env:LOCALAPPDATA "Programs\Inno Setup 6\ISCC.exe"),
    "C:\Program Files (x86)\Inno Setup 6\ISCC.exe",
    "C:\Program Files\Inno Setup 6\ISCC.exe"
) | Where-Object { $_ -and (Test-Path $_) }

$Iscc = $IsccCandidates | Select-Object -First 1
if (-not $Iscc) {
    throw "No se encontró ISCC.exe (Inno Setup 6). Instálalo con: winget install JRSoftware.InnoSetup"
}

Write-Host "==> Compilando instalador con Inno Setup ($Iscc)..." -ForegroundColor Cyan
New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
& $Iscc "/DAppVersion=$Version" (Join-Path $InstallerDir "LumenIPTV.iss")
if ($LASTEXITCODE -ne 0) { throw "ISCC.exe falló con código $LASTEXITCODE." }

$SetupExe = Join-Path $OutputDir "LumenIPTV-Setup-v$Version-x64.exe"
$SetupMB = [math]::Round((Get-Item $SetupExe).Length / 1MB, 1)
Write-Host "==> Instalador generado: $SetupExe ($SetupMB MB)" -ForegroundColor Green
