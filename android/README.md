# LumenIPTV — Android

Port nativo para Android (**Kotlin + Jetpack Compose + Material 3 + Media3 ExoPlayer**) con la estética **Cinema Glass** de LumenIPTV.

## Requisitos
- JDK 17 o superior (compatible con JDK 22)
- Android SDK (API 35, `build-tools;35.0.0`, `platform-tools`) con `ANDROID_HOME` configurado

## Compilar APK

```powershell
# Ejecutar tests unitarios
.\gradlew.bat testDebugUnitTest

# Compilar APK Debug
.\gradlew.bat assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.
