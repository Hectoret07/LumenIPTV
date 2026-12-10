# LumenIPTV — Android y Android TV / Google TV

Aplicación nativa universal para **Android (móvil/tablet)** y **Android TV / Google TV** escrita en **Kotlin + Jetpack Compose + Material 3 + Media3 ExoPlayer**, con la estética **Cinema Glass** de LumenIPTV.

## Características destacadas
- **APK universal (Móvil + TV + Android Auto):** declara `LEANBACK_LAUNCHER` + banner TV (`tv_banner.png`) para Android TV y `CarAppService` (`LumenCarAppService`) para **Android Auto en estacionado** (menús nativos paginados + ExoPlayer sobre `SurfaceCallback` con pausa automática en movimiento).
- **Probar Android Auto sin bajar al coche (Desktop Head Unit):** conecta el móvil por USB con *"Iniciar servidor de unidad principal"* activo en Android Auto y ejecuta `.\run_android_auto_dhu.ps1`.
- **Carga de listas por código QR en Android TV:** servidor HTTP local (`TvPlaylistServer`) para pegar una URL o subir un `.m3u`/`.m3u8` desde el navegador del móvil sin escribir con el mando.
- **Transmitir a la TV (Google Cast + `LocalCastProxy`):** proxy local integrado con cabeceras CORS, reescritura HLS y segmentación al vuelo **MPEG-TS → HLS en vivo** para reproducir canales IPTV en Chromecast / Google TV / Android TV, más accesos a Miracast / Smart View y apps externas.
- **Reproductor Media3 ExoPlayer (`TextureView`):** soporte de HLS, DASH y RTSP con cabeceras `User-Agent`/`Referer`, pistas de audio, subtítulos integrados y externos (`.srt`/`.vtt`/`.ass`), modos de aspecto (`Auto`, `Zoom`, `Estirar`, `16:9`, `4:3`) y **Picture-in-Picture (PiP)**.

## Requisitos
- JDK 17–21 (probado con Temurin JDK 21)
- Android SDK (API 35, `build-tools;35.0.0`, `platform-tools`) con `ANDROID_HOME` configurado o `local.properties`

## Compilar y probar

```powershell
# Ejecutar tests unitarios (parser M3U, proxy Cast HLS/TS y servidor QR de TV)
.\gradlew.bat testDebugUnitTest

# Compilar APK universal (Móvil + Android TV)
.\gradlew.bat assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.
