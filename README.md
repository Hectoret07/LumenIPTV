# LumenIPTV

Reproductor IPTV **100% nativo** multiplataforma en un único repositorio, con estética **Cinema Glass** compartida entre escritorio y móvil.

## Estructura del repositorio

| Carpeta | Plataforma | Stack nativo | Motor de vídeo |
|---|---|---|---|
| [`pc/`](./pc) | Windows (Escritorio) | **Rust** + `eframe` / `egui` (GPU) | **LibVLC 3.x** (FFI dinámico + RGBA triple-buffer) |
| [`android/`](./android) | Android 7.0+ (API 24–35) | **Kotlin** + **Jetpack Compose** + Material 3 | **AndroidX Media3 ExoPlayer** (HLS, DASH, RTSP) |

## Características principales (PC y Android)

- **Listas M3U / M3U8:** carga por **URL** o **archivo local**, con soporte completo de `#EXTINF` (`tvg-logo`, `group-title`, `tvg-id`, `tvg-name`), `#EXTGRP`, `#EXTVLCOPT` (`http-user-agent`, `http-referrer`) y `#KODIPROP`.
- **Organización:** categorías con contador, buscador instantáneo, **Favoritos**, **Recientes** y múltiples listas guardadas.
- **Controles avanzados:**
  - Selector de **pistas de audio** en vivo.
  - Selector de **subtítulos integrados** + carga de archivos externos (`.srt`, `.vtt`, `.ass`).
  - **Relación de aspecto** (`Automático`, `16:9`, `4:3`, `Zoom`, `Rellenar`, y `21:9` / `16:10` en PC).
  - **Pantalla completa inmersiva** con HUD flotante translúcido auto-ocultable (y modo Picture-in-Picture en Android).
  - Búfer de red configurable y lista de canales de prueba abierta integrada.

## Compilación rápida

### PC (Windows / Rust)
```powershell
cd pc
cargo build --release
.\target\release\lumen-iptv.exe
```
> Requiere VLC Media Player (64-bit) instalado en `C:\Program Files\VideoLAN\VLC` o la variable `VLC_PATH`.

### Android (Kotlin / Compose)
```powershell
cd android
.\gradlew.bat assembleDebug
```
> El APK generado queda en `android/app/build/outputs/apk/debug/app-debug.apk`.
