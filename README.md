# EcualiQ

Ecualizador de audio para Android (estilo Poweramp Equalizer). Captura el audio que reproducen otras apps (YouTube, YouTube Music, juegos, etc.), lo procesa con una cadena DSP propia y lo emite ya ecualizado por el stream multimedia, funcionando como ecualizador **global** sin root.

Repositorio: <https://github.com/Acd212/EcualiQ>

## Características

- **Ecualizador gráfico de 10 bandas** (31, 62, 125, 250, 500, 1k, 2k, 4k, 8k y 16k Hz), ±12 dB por banda, con faders verticales táctiles (toque = salto, doble toque = reset) y accesibles para TalkBack.
- **Preamplificador** ±15 dB para dejar margen al limitador y evitar saturación.
- **Ecualizador paramétrico de 8 bandas** con tipo de filtro (campana, graves/low-shelf, agudos/high-shelf), frecuencia (20 Hz–20 kHz), ganancia (±12 dB) y **Q** (0,3–10) por banda, con restablecimiento individual.
- **Compresor** con rodilla suave (knee 0–24 dB) y **modo multibanda** (graves / medios / agudos), con umbral, relación, ataque, liberación y ganancia de compensación.
- **Limitador** de seguridad (umbral y liberación) como última etapa.
- **Estéreo 3D** con ensanchado mid/side, crossfeed para auriculares y reverb corta mezclable.
- **AGC** (igualación automática de volumen) con objetivo y ganancia máxima configurables.
- **Balance L/R** independiente (±12 dB por canal), desactivado por defecto.
- **9 presets integrados**: Flat, Rock, Pop, Jazz, Clásica, Vocal, Grave, Agudos y Electrónica.
- **Presets personalizados**: guarda, aplica y elimina tus propios ajustes completos.
- **Persistencia con DataStore**: todos los parámetros se guardan automáticamente y se restauran al arrancar.
- **Copia de seguridad JSON**: exporta e importa ajustes + presets en un solo archivo.
- **Importar/exportar formatos externos**: ParametricEQ/AutoEQ (`Preamp:` + `GraphicEQ:`) y Peace/EqualizerAPO (`Filter N: ON PK/LSC/HSC Fc … Hz Gain … dB Q …`), con interpolación logarítmica a las 10 bandas.
- **Notificación persistente** con acciones **Pausar** (bypass temporal sin detener la captura), **Reanudar** y **Apagar** (detiene el servicio y cierra); tocar la notificación abre la app.
- **Actualizaciones desde GitHub**: la app puede consultar la última release pública de GitHub y descargar/instalar el APK nuevo (solo desde dominios de GitHub por HTTPS, con verificación de tamaño y firma).
- **Botones "Predeterminados"** en cada sección (ecualizador, compresor, limitador, 3D, AGC, balance, nivel de salida y cada banda paramétrica).
- **Tema oscuro OLED** con navegación inferior de 5 pestañas: Ecualizador, Paramétrico, Efectos, Volumen y Ajustes.

## Requisitos

- **Android 10 (API 29) o superior** — probado en un dispositivo físico con **Android 14**.
- **Sin root**: la captura de audio interno se hace con `MediaProjection` (`AudioPlaybackCapture`).
- Para compilar: **JDK 17 o superior (recomendado JDK 21)** y **Android SDK** con la plataforma 36 (`compileSdk 36`, `minSdk 29`, `targetSdk 35`).

## Compilación e instalación

```bash
export JAVA_HOME="/ruta/a/jdk-21"
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"

# Debug
./gradlew :app:assembleDebug --no-daemon
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Release (firmado si existe keystore.properties; si no, sin firmar)
./gradlew :app:assembleRelease --no-daemon
adb install -r app/build/outputs/apk/release/app-release.apk
```

Ajusta `JAVA_HOME` y `ANDROID_HOME` a donde tengas instalados el JDK y el Android SDK en tu máquina. El dispositivo debe estar conectado por USB con la depuración USB activada (`adb devices` para verificarlo).

Para ejecutar las pruebas unitarias:

```bash
./gradlew :app:testDebugUnitTest --no-daemon
```

## Permiso DUMP obligatorio

Para **silenciar el audio original** de las demás apps (y así evitar el eco de "audio original + audio procesado a la vez"), EcualiQ necesita leer las sesiones de audio del sistema mediante `dumpsys audio`. Eso requiere el permiso de desarrollo `DUMP`, que no se puede conceder desde la interfaz: hay que darlo por ADB **después de instalar**:

```bash
adb shell pm grant com.ecualiq.app android.permission.DUMP
```

Ten en cuenta:

- El permiso se **pierde al desinstalar la app**. Tras desinstalar y reinstalar (o instalar un APK de firma distinta), hay que **volver a concederlo** con el mismo comando. Una simple actualización con `adb install -r` (misma firma) lo conserva.
- La pantalla **Ajustes → Permisos → "Lectura de sesiones (DUMP)"** muestra si está concedido o falta.
- Sin `DUMP`, no se pueden identificar las sesiones de las demás apps para silenciarlas: el audio original suena sin procesar (el ecualizador no sustituye la señal original).

## Uso

1. Abre EcualiQ y concede los permisos de **micrófono/captura de audio** y **notificaciones** (Ajustes o cuando lo pida).
2. Concede el permiso **DUMP** por ADB (ver sección anterior).
3. En la pestaña **Ecualizador**, pulsa **"Activar ecualizador global"** y acepta el diálogo del sistema de grabación/proyección de audio.
4. Reproduce audio en cualquier app compatible (YouTube, navegadores, juegos, etc.). EcualiQ silencia cada sesión original y emite solo el audio procesado por `USAGE_MEDIA`, de modo que el volumen físico y los auriculares funcionan como siempre.
5. **Notificación persistente**:
   - **Pausar**: activa el bypass temporal (el servicio sigue vivo y capturando, pero el audio pasa sin procesar). El botón pasa a **Reanudar**.
   - **Apagar**: detiene la captura, cierra el servicio y elimina la notificación.
   - Tocar la notificación abre la app.
6. Ajusta a tu gusto: EQ gráfico y preamp (Ecualizador), paramétrico de 8 bandas (Paramétrico), compresor/limitador/3D (Efectos), AGC y balance (Volumen), y copias de seguridad/imports (Ajustes).

## Actualizaciones

El apartado **Ajustes → Actualización** permite comprobar manualmente si hay una versión nueva:

- Pulsa **"Buscar actualizaciones"**: la app consulta la última release pública de `https://github.com/Acd212/EcualiQ` mediante `https://api.github.com/repos/Acd212/EcualiQ/releases/latest`.
- Si la versión publicada es mayor que la instalada, muestra la versión, las notas, la fecha y el tamaño del APK.
- **"Descargar e instalar"** descarga el asset `.apk` por HTTPS desde dominios de GitHub, verifica que el tamaño coincide con el publicado y que la firma del APK coincide con el certificado de la app instalada, y abre el instalador del sistema. La primera vez el sistema pedirá activar "Instalar apps desconocidas" para EcualiQ.
- La comprobación es **solo manual** (no se consulta GitHub automáticamente).

Para publicar una actualización: crea una release con tag `vX.Y` (p. ej. `v1.0`) y adjunta como asset el APK firmado con la misma clave release (p. ej. `EcualiQ-1.0.apk`).

**Nota sobre firmas:** la primera vez que se pase de una build *debug* a la build *release* hay que desinstalar la debug (las firmas son distintas), instalar la release y volver a conceder `DUMP`. A partir de ahí, las actualizaciones firmadas con la misma clave release se instalan encima conservando ajustes y presets.

## Seguridad y privacidad

- **No se versionan** claves, contraseñas, configuración local ni documentos internos: `.gitignore` excluye `keystore/`, `keystore.properties`, `local.properties`, `estructura.md`, `icono/`, `app/build/`, `.gradle/`, `.kotlin/` y `*.apk`.
- `android:allowBackup="false"` y `android:usesCleartextTraffic="false"`.
- El actualizador solo acepta **HTTPS** contra dominios de GitHub (`github.com`, `*.github.com`, `*.githubusercontent.com`), descarga a un archivo temporal `.part`, valida el tamaño y **compara la firma del APK** con la de la app instalada antes de lanzar el instalador.
- El permiso `DUMP` es un permiso de desarrollo que se concede manualmente por ADB.
- Permisos declarados: `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `MODIFY_AUDIO_SETTINGS`, `WAKE_LOCK`, `DUMP`, `INTERNET` y `REQUEST_INSTALL_PACKAGES`.

## Firma de release (local)

El repositorio **no incluye keystore ni contraseñas**. Para firmar el APK release localmente, crea en la raíz un archivo `keystore.properties` (ignorado por Git):

```properties
storeFile=keystore/ecualiq-release.jks
storePassword=TU_CONTRASEÑA
keyAlias=ecualiq
keyPassword=TU_CONTRASEÑA
```

- Si `keystore.properties` y el archivo `.jks` existen, `app/build.gradle.kts` firma el release con esa configuración.
- Si no existen, el release se genera **sin firmar** (`app-release-unsigned.apk`) y el build no falla.
- **Nunca subas** `keystore.properties`, el `.jks` ni sus contraseñas a GitHub o a ningún servicio público. Haz copia de seguridad local del keystore: sin él no se pueden instalar actualizaciones encima de la app ya publicada.

## Limitaciones conocidas

- **Spotify bloquea la captura interna de audio** (`ALLOW_CAPTURE_BY_NONE`), por lo que su sonido no se puede procesar: hace falta una versión modificada (p. ej. Revanced) que permita la captura.
- **YouTube Music no estaba instalado** en el dispositivo de pruebas, así que su compatibilidad no fue verificada.
- **Sin root**: la captura usa `MediaProjection`, y Android muestra el **diálogo de confirmación del sistema en cada activación** (el token es de un solo uso). Es un comportamiento del sistema, no evitable.
- El permiso **`DUMP` es de desarrollo** y se pierde al desinstalar; hay que volver a concederlo.
- Existe una **latencia propia de MediaProjection** (decenas de ms según dispositivo). En música es irrelevante; en vídeo puede notarse como una ligera desincronía A/V.
- **No incluye reproductor local** por ahora: procesa solo el audio de otras apps.
- La **salida procesada va por `USAGE_MEDIA`** (stream multimedia): el volumen lo controlan los botones multimedia normales y la salida se enruta como cualquier reproducción (altavoz, auriculares, Bluetooth).

## Estructura del proyecto

```
EcualiQ/
├── .gitignore                        # Excluye secretos, build y documentos internos
├── README.md                         # Este archivo
├── build.gradle.kts                  # Build raíz
├── settings.gradle.kts
├── gradle.properties
├── gradle/libs.versions.toml         # Version catalog
├── gradlew / gradlew.bat
└── app/
    ├── build.gradle.kts              # Versión, firma release opcional, R8 en release
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml   # Permisos, CaptureService, FileProvider
        │   ├── res/                   # Iconos vectoriales, strings, temas, update_paths.xml
        │   └── java/com/ecualiq/app/
        │       ├── MainActivity.kt   # Permisos + MediaProjection + navegación
        │       ├── EcualiQApp.kt     # Application: inicializa EqStorage
        │       ├── audio/
        │       │   ├── AudioModels.kt      # AudioParams, ParamBand, FilterType, EqPreset
        │       │   ├── AudioState.kt       # Estado global (StateFlow)
        │       │   ├── Biquad.kt           # Filtros biquad
        │       │   ├── DspChain.kt         # Cadena DSP completa
        │       │   ├── Presets.kt          # 9 presets integrados
        │       │   └── CaptureService.kt   # FGS: captura MediaProjection, mute por sesión, notificación
        │       ├── data/
        │       │   ├── EqStorage.kt        # DataStore + JSON, presets y backup
        │       │   └── PresetExchange.kt   # Import/export ParametricEQ, AutoEQ y Peace
        │       ├── update/
        │       │   └── GitHubUpdater.kt    # GitHub Releases: consulta, descarga, firma e instalador
        │       └── ui/
        │           ├── EcualiQApp.kt       # Scaffold + navegación inferior
        │           ├── theme/              # Tema oscuro Material 3
        │           ├── components/VerticalFader.kt  # Fader accesible (TalkBack)
        │           └── screens/            # Equalizer, Parametric, Effects, Volume y Settings
        └── test/
            └── java/com/ecualiq/app/
                ├── data/PresetExchangeTest.kt
                └── update/GitHubUpdaterTest.kt
```

## Estado del proyecto

- [x] Fase 0 — Spike de viabilidad del modo global (captura MediaProjection).
- [x] Fase 1 — Base del proyecto (Gradle, Compose, icono, tema, navegación).
- [x] Fase 2 — Motor DSP completo + UI + persistencia.
- [x] Fase 3 — Modo global + notificación persistente (Pausar/Reanudar/Apagar).
- [x] Fase 4 — Pulido y release: accesibilidad, import/export, copia de seguridad, firma release.
- [x] Actualizador GitHub, optimizaciones de rendimiento (LazyColumn, notificaciones, R8) y seguridad (HTTPS, validación de firma, sin secretos en el repo).

Versión actual: **1.0** (`versionName "1.0"`).

## Licencia

Sin licencia definida. Uso personal.
