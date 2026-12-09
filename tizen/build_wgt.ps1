param(
    [string]$Version = "1.4.0",
    [string]$SignProfile = ""
)

$ErrorActionPreference = "Stop"

$TizenDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$OutDir = Join-Path $TizenDir "output"
New-Item -ItemType Directory -Path $OutDir -Force | Out-Null

$WgtName = "LumenIPTV-v$Version-SamsungTizen.wgt"
$WgtPath = Join-Path $OutDir $WgtName

# Update version in config.xml
$ConfigXmlPath = Join-Path $TizenDir "config.xml"
$cfg = Get-Content $ConfigXmlPath -Raw
$cfg = $cfg -replace 'version="[^"]+"', "version=`"$Version`""
Set-Content -Path $ConfigXmlPath -Value $cfg -NoNewline

# If Tizen Studio CLI is installed and a signing profile was provided, build a signed WGT
$TizenCli = Get-Command tizen -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -ErrorAction SilentlyContinue
if ($TizenCli -and $SignProfile) {
    Write-Host "==> Empaquetando y firmando con Tizen Studio CLI (perfil: $SignProfile)..." -ForegroundColor Cyan
    & $TizenCli package -t wgt -s $SignProfile -- $TizenDir -o $OutDir
    $Signed = Get-ChildItem $OutDir -Filter "*.wgt" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($Signed -and $Signed.FullName -ne $WgtPath) {
        Move-Item $Signed.FullName $WgtPath -Force
    }
} else {
    Write-Host "==> Empaquetando widget W3C/Tizen (.wgt sin firma de desarrollador)..." -ForegroundColor Cyan
    $Stage = Join-Path $OutDir "stage_wgt"
    if (Test-Path $Stage) { Remove-Item -Recurse -Force $Stage }
    New-Item -ItemType Directory -Path $Stage | Out-Null

    foreach ($item in @("config.xml", "index.html", "icon.png", "css", "js")) {
        $src = Join-Path $TizenDir $item
        if (Test-Path $src) {
            Copy-Item $src (Join-Path $Stage $item) -Recurse -Force
        }
    }

    if (Test-Path $WgtPath) { Remove-Item $WgtPath -Force }
    $ZipTmp = Join-Path $OutDir "tmp_wgt.zip"
    if (Test-Path $ZipTmp) { Remove-Item $ZipTmp -Force }
    Compress-Archive -Path (Join-Path $Stage "*") -DestinationPath $ZipTmp -CompressionLevel Optimal
    Move-Item $ZipTmp $WgtPath -Force
    Remove-Item -Recurse -Force $Stage
}

$SizeKB = [math]::Round((Get-Item $WgtPath).Length / 1KB, 1)
Write-Host "==> Paquete Tizen generado: $WgtPath ($SizeKB KB)" -ForegroundColor Green
