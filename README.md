# LumenIPTV

Reproductor IPTV multiplataforma en un único repositorio con estética **Cinema Glass** unificada para **Windows**, **Android**, **Android TV / Google TV**, **Android Auto (estacionado)** y **Samsung Smart TV (Tizen)**.

Descarga los binarios listos para usar desde [**GitHub Releases**](https://github.com/Hectoret07/LumenIPTV/releases/latest):
- **Windows 64-bit:** `LumenIPTV-Setup-v1.4.0-x64.exe` *(instalador autocontenido con LibVLC incluido, sin requisitos previos)*
- **Android, Android TV y Android Auto:** `LumenIPTV-v1.5.0-Android.apk` *(APK universal móvil + TV + coche estacionado)*
- **Samsung Smart TV (Tizen):** `LumenIPTV-v1.4.0-SamsungTizen.wgt` *(paquete Tizen Web con motor hardware AVPlay)*

---

## Estructura del repositorio

| Carpeta | Plataforma | Stack | Motor de vídeo |
|---|---|---|---|
| [`pc/`](./pc) | Windows 64-bit (Escritorio) | **Rust** + `eframe` / `egui` (`wgpu` DirectX 12) + **Inno Setup 6** | **LibVLC 3.x** (FFI dinámico + pool de buffers RGBA) |
| [`android/`](./android) | Android 7.0+ y **Android TV / Google TV** | **Kotlin** + **Jetpack Compose** + Material 3 | **AndroidX Media3 ExoPlayer** (HLS, DASH, RTSP) + **Google Cast** (`LocalCastProxy`) |
| [`tizen/`](./tizen) | **Samsung Smart TV (Tizen 3.0+)** | **Tizen Web** (HTML / CSS / JS, 10-foot TV UI) | **Samsung `webapis.avplay`** por hardware *(con respaldo HTML5 en navegador de PC)* |

---

## Características principales

### Comunes en todas las plataformas
- **Listas M3U / M3U8:** carga por **URL** o **archivo local**, con soporte completo de `#EXTINF` (`tvg-logo`, `group-title`, `tvg-id`, `tvg-name`), `#EXTGRP`, `#EXTVLCOPT` (`http-user-agent`, `http-referrer`) y `#KODIPROP`.
- **Organización:** categorías con contador, buscador instantáneo, **Favoritos**, **Recientes**, múltiples listas guardadas (con opción de copiar enlace) y lista de canales de prueba abierta integrada.
- **Controles avanzados:**
  - Selector de **pistas de audio** en vivo.
  - Selector de **subtítulos integrados** + carga de archivos externos (`.srt`, `.vtt`, `.ass`).
  - **Relación de aspecto** (`Automático`, `16:9`, `4:3`, `Zoom`, `Rellenar`, y `21:9` / `16:10` en PC).
  - **Pantalla completa inmersiva** con HUD flotante translúcido auto-ocultable y búfer de red configurable.

### Exclusivas por plataforma
- **Windows (`pc/`):**
  - **Instalador autocontenido (`LumenIPTV-Setup-v1.4.0-x64.exe`):** empaqueta el runtime privado filtrado de LibVLC 64-bit e icono nativo sin necesidad de instalar VLC aparte.
  - Renderizado GPU **`wgpu` (DirectX 12)** con `vsync`, amplificación de volumen hasta **150%** y soporte *drag & drop* para listas `.m3u` y subtítulos.
- **Android y Android TV / Google TV (`android/`):**
  - **Cast a la TV integrado (`LocalCastProxy`):** descubre **Chromecast / Google TV / Android TV** en tu Wi-Fi y usa un proxy HTTP local con CORS + conversión automática **MPEG-TS → HLS en vivo** para que cualquier canal IPTV funcione en la TV; incluye también accesos a Miracast / Smart View y apps externas.
  - **Modo Android TV automático (`LEANBACK_LAUNCHER` + banner TV):** interfaz 10-foot controlada con mando D-Pad (`CH±`, flechas, `OK`) y **carga de listas por código QR desde el móvil** sin teclear con el mando.
  - **Soporte Android Auto (estacionado):** `CarAppService` nativo con menús de Favoritos, Recientes, Categorías y Listas (paginados según el límite del coche) y reproductor ExoPlayer directo en `SurfaceCallback` con pausa automática en movimiento (requiere activar *Fuentes desconocidas* en Android Auto).
  - **Picture-in-Picture (PiP)** automático en móvil con ocultación inteligente del HUD.
- **Samsung Smart TV (`tizen/`):**
  - Interfaz 10-foot controlada con **mando Samsung** (`▲▼◀▶`, `OK`, `Volver`, `CH±` y botones de colores Rojo/Verde/Amarillo/Azul para Favoritos, Audio, Subtítulos y Aspecto).
  - Decodificación nativa por hardware con **`webapis.avplay`** (HLS, MPEG-TS, MP4, subtítulos y pistas de audio).

---

## Compilación desde código fuente

### 1. Windows (`pc/`)
```powershell
cd pc
cargo test
cargo build --release

# Generar el instalador autocontenido con Inno Setup 6 y LibVLC filtrado
cd installer
.\build_installer.ps1 -Version "1.4.0"
```
> Para compilar el instalador en desarrollo se requiere Rust (`x86_64-pc-windows-msvc`), VLC 64-bit en `C:\Program Files\VideoLAN\VLC` e Inno Setup 6 (`winget install JRSoftware.InnoSetup`). El usuario final del instalador **no necesita VLC**.

### 2. Android y Android TV (`android/`)
```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleDebug
```
> Requiere JDK 17–21 y Android SDK API 35. El APK universal generado queda en `android/app/build/outputs/apk/debug/app-debug.apk`.

### 3. Samsung Smart TV — Tizen (`tizen/`)
```powershell
cd tizen
.\build_wgt.ps1 -Version "1.4.0"
```
> El paquete `.wgt` se genera en `tizen/output/LumenIPTV-v1.4.0-SamsungTizen.wgt`. Consulta [`tizen/README.md`](./tizen/README.md) para firmarlo e instalarlo en tu televisor Samsung mediante Modo Desarrollador.
