# LumenIPTV — Samsung Smart TV (Tizen OS)

Aplicación **Tizen Web** optimizada para **Samsung Smart TV (Tizen 3.0+, modelos 2017–2026)** con estética **Cinema Glass**, navegación completa con mando Samsung y motor de vídeo nativo por hardware **`webapis.avplay`**.

## Características
- **Motor nativo Samsung `AVPlay`:** decodificación por hardware de streams **HLS (`.m3u8`), MPEG-TS (`.ts`) y MP4/VOD**, cambio de pistas de audio, subtítulos y relación de aspecto (`Auto`, `Rellenar`, `Zoom`).
- **Control total con mando Samsung:**
  - `▲ ▼ ◀ ▶` y `OK`: navegación por guías, categorías, favoritos, recientes y listas.
  - `CH+` / `CH-` (o `▲`/`▼` sin HUD): zapping rápido de canales.
  - Botones de color durante la reproducción: **Rojo** (Favorito), **Verde** (Audio), **Amarillo** (Subtítulos), **Azul** (Relación de aspecto).
  - `Return` / `Volver`: oculta el HUD, regresa a la guía o sale de la app.
- **Vista previa en navegador de PC:** si abres `index.html` en Chrome/Edge, usa automáticamente un reproductor HTML5 de respaldo para probar la interfaz sin TV.

## Cómo instalar en tu Samsung Smart TV (Modo Desarrollador)
Samsung exige firmar los paquetes `.wgt` con un certificado gratuito de desarrollador Samsung antes de instalarlos por Wi-Fi:

1. **En tu TV Samsung:**
   - Abre la tienda **Apps**.
   - Pulsa `1 2 3 4 5` con el mando para activar **Developer Mode**.
   - Actívalo, escribe la **IP local de tu PC** y reinicia la TV (mantén pulsado el botón de encendido hasta que aparezca el logo Samsung).
2. **En tu PC (con Tizen Studio):**
   - Instala **Tizen Studio** con la extensión **Samsung TV Extension** y crea un certificado de desarrollador gratuito con tu cuenta Samsung (*Certificate Manager*).
   - Conecta con tu TV y firma/instala el paquete:
     ```powershell
     sdb connect <IP_DE_TU_TV>:26101
     .\build_wgt.ps1 -Version "1.4.0" -SignProfile "<NOMBRE_DE_TU_PERFIL>"
     tizen install -n LumenIPTV-v1.4.0-SamsungTizen.wgt -t <NOMBRE_DISPOSITIVO_TV>
     ```
