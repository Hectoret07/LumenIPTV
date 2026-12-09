# LumenIPTV

Reproductor IPTV **nativo de escritorio** para Windows escrito en **Rust** (`eframe`/`egui`) con motor de reproducción **LibVLC**.

## Características principales

- **100% Nativo (sin navegador ni WebView):** Interfaz GPU en Rust + motor nativo LibVLC 3.x cargado dinámicamente.
- **Listas M3U / M3U8:**
  - Carga por **URL** (HTTP/HTTPS) o **archivo local** (`.m3u` / `.m3u8`), con soporte de arrastrar y soltar (*drag & drop*).
  - Soporte de etiquetas `#EXTINF` (`tvg-logo`, `group-title`, `tvg-id`, `tvg-name`), `#EXTGRP`, `#EXTVLCOPT` (`http-user-agent`, `http-referrer`) y `#KODIPROP`.
  - Gestión de múltiples listas guardadas + lista de prueba integrada.
- **Navegación rápida:**
  - **Categorías** automáticas con contador de canales.
  - **Buscador instantáneo** (`Ctrl+F`) y lista virtualizada capaz de mover miles de canales sin tirones.
  - **Favoritos** (`★`) y **Recientes** guardados automáticamente.
  - Descarga asíncrona de logotipos de canales con caché en memoria.
- **Controles avanzados de reproducción:**
  - **Pistas de audio** seleccionables en vivo y amplificación de volumen hasta **150%**.
  - **Subtítulos** integrados + carga de archivos externos (`.srt`, `.ass`, `.ssa`, `.vtt`, `.sub`, también arrastrando sobre la ventana).
  - **Relación de aspecto:** `Automático`, `16:9`, `4:3`, `21:9 (Cine)`, `16:10`, `Rellenar` y `Zoom (Recortar)`.
  - **Pantalla completa** (`F` o doble clic sobre el vídeo) con barra HUD translúcida que se oculta automáticamente.
  - Barra de progreso interactiva en streams VOD / rebobinables y configuración de búfer de red.

## Requisitos

- **VLC Media Player (64 bits)** instalado en `C:\Program Files\VideoLAN\VLC` (o definir la variable de entorno `VLC_PATH`, o colocar los DLL y carpeta `plugins` en una subcarpeta `vlc\` junto al ejecutable).
- Para compilar desde código fuente: Rust (toolchain `x86_64-pc-windows-msvc`).

## Compilar y ejecutar

```powershell
# Ejecutar en modo desarrollo
cargo run

# Compilar ejecutable optimizado (release)
cargo build --release
.\target\release\lumen-iptv.exe

# Generar instalador autocontenido de Windows (con Inno Setup 6 y runtime LibVLC filtrado)
.\installer\build_installer.ps1 -Version "1.2.0"
```

## Atajos de teclado

| Atajo | Acción |
|---|---|
| `Espacio` | Reproducir / Pausar |
| `F` o Doble clic | Pantalla completa |
| `Esc` | Salir de pantalla completa / cerrar ventanas |
| `M` | Silenciar / Activar sonido |
| `↑` / `↓` | Subir / Bajar volumen (0–150%) |
| `A` | Cambiar relación de aspecto |
| `S` | Mostrar / Ocultar panel lateral de canales |
| `RePág` / `AvPág` | Canal anterior / siguiente |
| `Ctrl + F` | Buscar canal |
| `Ctrl + O` | Abrir archivo M3U / M3U8 local |
