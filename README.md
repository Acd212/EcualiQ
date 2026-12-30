# EcualiQ

Ecualizador de audio para Android (estilo Poweramp Equalizer). Captura el audio que reproducen otras apps (YouTube, YouTube Music, juegos, etc.), lo procesa con una cadena DSP propia y lo emite ya ecualizado por el stream multimedia, funcionando como ecualizador **global** sin root.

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

## Permiso DUMP

EcualiQ necesita el permiso `DUMP` para silenciar el audio original de otras apps y evitar que se escuche doble.

Pasos:
1. Instala la app en el móvil.
2. Conecta el móvil al ordenador con la depuración USB activada.
3. Ejecuta en una terminal:
   ```bash
   adb shell pm grant com.ecualiq.app android.permission.DUMP
   ```
4. Abre EcualiQ y activa el ecualizador global.

Notas:
- Solo hay que hacerlo una vez.
- Se pierde si desinstalas la app: si la reinstalas, repite el paso 3.
- En **Ajustes → Permisos** puedes ver si está concedido.

## Requisitos

- **Android 10 o superior**
- **Sin root**: la captura de audio interno se hace con `MediaProjection` (`AudioPlaybackCapture`).

## Limitaciones conocidas

- **Spotify bloquea la captura interna de audio** (`ALLOW_CAPTURE_BY_NONE`), por lo que su sonido no se puede procesar: hace falta una versión modificada (p. ej. Revanced) que permita la captura.
- **YouTube Music no estaba instalado** en el dispositivo de pruebas, así que su compatibilidad no fue verificada.
- **Sin root**: la captura usa `MediaProjection`, y Android muestra el **diálogo de confirmación del sistema en cada activación** (el token es de un solo uso). Es un comportamiento del sistema, no evitable.
- El permiso **`DUMP`** **es de desarrollo** y se pierde al desinstalar; hay que volver a concederlo.
- Existe una **latencia propia de MediaProjection** (decenas de ms según dispositivo). En música es irrelevante; en vídeo puede notarse como una ligera desincronía A/V.
- **No incluye reproductor local** por ahora: procesa solo el audio de otras apps.
- La **salida procesada va por** **`USAGE_MEDIA`** (stream multimedia): el volumen lo controlan los botones multimedia normales y la salida se enruta como cualquier reproducción (altavoz, auriculares, Bluetooth).

## Licencia

MIT. Consulta el archivo [LICENSE](LICENSE).
