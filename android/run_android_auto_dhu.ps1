param(
    [string]$SdkRoot = "C:\Users\hrues\AppData\Local\Android\Sdk"
)

$ErrorActionPreference = "Stop"

$Adb = Join-Path $SdkRoot "platform-tools\adb.exe"
$Dhu = Join-Path $SdkRoot "extras\google\auto\desktop-head-unit.exe"

if (-not (Test-Path $Dhu)) {
    throw "No se encontró desktop-head-unit.exe en '$Dhu'. Instálalo con: sdkmanager `"extras;google;auto`""
}

Write-Host "==> Comprobando móvil conectado por USB (ADB)..." -ForegroundColor Cyan
& $Adb devices

Write-Host "==> Redirigiendo puerto de Android Auto Head Unit Server (tcp:5277)..." -ForegroundColor Cyan
& $Adb forward tcp:5277 tcp:5277

Write-Host ""
Write-Host "Asegúrate de tener en tu móvil:" -ForegroundColor Yellow
Write-Host "  1. Ajustes -> Android Auto -> pulsar 10 veces 'Versión' para activar Modo Desarrollador"
Write-Host "  2. Menú (3 puntos) -> Ajustes de desarrollador -> activar 'Fuentes desconocidas'"
Write-Host "  3. Menú (3 puntos) -> 'Iniciar servidor de unidad principal' (Start head unit server)"
Write-Host ""
Write-Host "==> Abriendo emulador oficial Android Auto (Desktop Head Unit)..." -ForegroundColor Green
& $Dhu
