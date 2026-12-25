<p align="center">
  <img src="docs/assets/ic_caminata.png" width="128" alt="Caminata Icon" />
</p>

# Caminata

Aplicación Android nativa **100% local-first** (Kotlin + Jetpack Compose + Material 3) para caminata guiada, telemetría híbrida con y sin GPS, aprendizaje automático incremental en el dispositivo, recomendación offline de audio, rutas peatonales reales, **Vista AR** y navegación con mapas vectoriales.

- **Web y descarga directa (GitHub Pages):** https://karnak1973.github.io/caminata/
- **Último APK para Android:** https://github.com/Karnak1973/caminata/releases/latest/download/caminata-android.apk
- **Diseño técnico completo:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

## Funcionalidades implementadas

### Fase 1 — Core y Telemetría
- Tracking GPS con `FusedLocationProviderClient` (y fallback automático a `LocationManager.GPS_PROVIDER`).
- Suavizado cinemático **Filtro de Kalman 2D ENU** (`KalmanFilter2D`) con covarianza adaptada a `accuracy²`, rechazo de rebotes urbanos por distancia de Mahalanobis y re-anclaje seguro (sin sumar saltos irreales ni emitir splits falsos).
- Cálculo de desnivel acumulado con barómetro calibrado o altitud GPS filtrada e histéresis vertical (`±2.5 m`).
- `WalkTrackingService` (`ForegroundService` con notificación persistente, `PARTIAL_WAKE_LOCK` acotado y controles Pausar/Reanudar/Finalizar).
- Avisos por voz en español (`TextToSpeech` offline con *audio ducking*).
- Persistencia local en **Room (SQLite)** con historial, parciales por km (`walk_km_splits`) y perfil biométrico.
- Renderizado con **MapLibre Native `11.11.0`** con soporte nativo para archivos locales **`.pmtiles`** (`pmtiles://file://...`) y estilo base offline de respaldo.

### Fase 2 — Cerebro ML Offline, BLE `0x180D` y Audio LinUCB
- **Regresión incremental RLS / Ridge** (`IncrementalRlsModel`) para esfuerzo percibido y velocidad sostenible, con factor de olvido y serialización binaria compacta en `ml_model_states`.
- **Calibrador automático de zancada** (`StrideCalibrator`) basado en tramos GPS limpios y arranque en frío por estatura (`0.415 × h`).
- **Curva de fatiga** (`FatigueCurveAnalyzer`): detecta el kilómetro crítico `k_drop` y propone *negative splits* o intervalos de caminata rápida.
- **Recomendador de audio offline** (`LinUcbAudioBandit`): Contextual Bandit Disjoint LinUCB sobre clústeres de BPM/categoría, escáner local (`MediaStore`), estimador PCM de BPM en segundo plano (`WorkManager`) y reproductor offline (`Media3 ExoPlayer`).
- **Pulsómetro BLE estándar (`0x180D`)**: escaneo, vinculación y lectura GATT de notificaciones `0x2A37` (UINT8/UINT16) desde **Perfil**.

### Fase 3 — Modo Sin GPS (PDR), DEM `.hgt` y Rutas Cercanas
- **Pedestrian Dead Reckoning (PDR)**: `StepDetector`, `AhrsHeadingFilter` (con rechazo de interferencias magnéticas `> 15%`), `PdrNavigator` e `ImuSensorSource` con **Hardware FIFO Batching** (`50 Hz`).
- **`RelativePdrCanvas`**: plano métrico 2D con rejilla adaptativa, rumbo en tiempo real y trayectoria relativa sin consumir GPS.
- **Estimador personalizado de tiempos** (`PersonalizedEtaEstimator`): discretización cada `50 m`, lector binario **SRTM `.hgt`** (`SrtmHgtElevationProvider`) y mezcla de la función de Tobler con los pesos RLS aprendidos (**Entreno / Zona 2 / Relax**).
- **Rutas cercanas interesantes**: caché espacial en Room (`lat_bucket`, `lon_bucket`), consulta opcional a **Overpass API** (OpenStreetMap, TTL 30 días), importación de POIs GeoJSON y generador offline de rutas circulares evitando vías rápidas (`LocalWalkGraphRouter`).

### Experiencia, AR y Coaching
- **Vista AR ligera (`CameraX` + sensores)**: muestra distancias y minutos estimados flotando sobre la cámara hacia parques, miradores, senderos y próximos tramos de tu ruta OSM, con modo brújula de respaldo.
- **Mapas OpenFreeMap + `.pmtiles`**: calles reales sin API key desde el primer arranque (caché automática) y prioridad a `.pmtiles` locales para uso 100% offline.
- **Rutas circulares por calles reales**: enrutado peatonal OpenStreetMap (`routing.openstreetmap.de/routed-foot`) con caché local en disco y bucles angulares amplios.
- **Tema `Sistema / Claro / Oscuro`** persistido en DataStore, con adaptación automática de barras del sistema, MapLibre y `RelativePdrCanvas`.
- **Retos y voz `es-ES`** (`ChallengeCoach` + `OfflineTtsCoach`): avisos en **kilómetros por hora** basados en desfase real (sin contradicciones con Zona 2), selector de voces en español de España y botón de prueba en **Perfil**.

## Requisitos y arquitectura

- **Min SDK**: 26 (Android 8.0+) · **Compile / Target SDK**: 35 · **JDK**: 17
- **Stack**: Kotlin `2.0.21`, Jetpack Compose + Material 3, MVVM + Clean Local-First (`ui` / `domain` / `data` / `service`), Hilt + KSP, Room (`v1 → v2 → v3`), DataStore, Coroutines/`StateFlow`, `WorkManager`, `Media3 ExoPlayer`, `MapLibre Native`, `OkHttp`.
- La capa `domain` es **Kotlin puro** (sin dependencias de Android), cubierta por **43 tests unitarios JVM**.

## Compilación y pruebas

```powershell
# Ejecutar los tests unitarios JVM (domain + parser BLE)
.\gradlew.bat :app:testDebugUnitTest

# Compilar APK de depuración
.\gradlew.bat :app:assembleDebug
```

## Licencia

Este proyecto se distribuye bajo la licencia **Apache License 2.0**. Consulta el archivo [LICENSE](LICENSE) para más detalles.
