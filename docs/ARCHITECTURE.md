# Arquitectura Técnica y Modelo de Datos — Caminata (Local-First Android)

Documento maestro de diseño técnico para **Caminata**, una aplicación Android nativa **100% local-first** orientada a caminata guiada, telemetría híbrida (GPS + PDR sin GPS), aprendizaje automático incremental en dispositivo, recomendación offline de audio y navegación con mapas vectoriales y enrutamiento local.

- **Plataforma objetivo**: Android nativo — **Min SDK 26 (Android 8.0+)**, Compile / Target SDK 35, JDK 17.
- **Stack base**: Kotlin 2.x, Jetpack Compose + Material 3, MVVM + Clean Architecture por capas (`ui` / `domain` / `data` / `service`), Room (SQLite + KSP), Hilt (DI), Coroutines & `StateFlow`, `DataStore`, `WorkManager`.
- **Alcance**: Evolución incremental de **Fase 1 (Core & Telemetría)**, **Fase 2 (ML & Audio)** y **Fase 3 (PDR & Mapas/Rutas Offline)** sin refactorizaciones destructivas.

> [!IMPORTANT]
> El principio rector del sistema es **cero dependencias críticas de red**: la app registra, aprende, prescribe, reproduce audio y enruta sin conexión a internet. La red únicamente interviene de forma oportunista (descarga inicial de paquetes regionales o caché de POIs vía Overpass API cuando el usuario lo solicita explícitamente).

---

## 1. Visión Arquitectónica y Estructura del Proyecto (MVVM + Clean Local-First)

La arquitectura separa estrictamente la interfaz, la lógica matemática/ML pura, la persistencia local y la integración con el hardware Android. El flujo de datos es unidireccional (UDF): los sensores y Room emiten flujos reactivos (`Flow`), `domain` transforma y actualiza modelos en memoria sin tocar APIs de Android, los `ViewModel` proyectan un estado inmutable `StateFlow<UiState>`, y Jetpack Compose renderiza.

```mermaid
flowchart TD
    subgraph UI["Capa UI (Jetpack Compose + Material 3)"]
        direction LR
        S1["SessionScreen"]
        S2["ExploreMapScreen"]
        S3["HistoryAnalyticsScreen"]
        S4["AudioCoachScreen"]
        MAP["Renderizador Dual (MapLibre / Canvas 2D PDR)"]
    end

    subgraph VM["Presentación (MVVM)"]
        VMS["ViewModels (StateFlow de UiState)"]
    end

    subgraph DOMAIN["Capa Domain (Kotlin puro, 0 deps Android)"]
        TEL["domain/telemetry (Kalman 2D, Detector Pasos, AHRS, Controlador Híbrido)"]
        ML["domain/ml (RLS/Ridge, Zancada, Fatiga Splits, LinUCB Audio)"]
        PRE["domain/prescription (Coaching WEIGHT_LOSS, PACE_PROGRESSION, RELAX)"]
        RTG["domain/routing (Estimador Personalizado Tobler + ML)"]
    end

    subgraph DATA["Capa Data (Persistencia Local y Caché Oportunista)"]
        DB["CaminataDatabase (Room SQLite)"]
        DS["DataStore (Preferencias y estado ligero)"]
        AUD["LocalAudioScanner (MediaStore, ID3 TBPM, PCM WorkManager)"]
        OVR["OverpassApiClient (Caché puntual OSM)"]
        OFF["Gestor Offline (.pmtiles/.mbtiles, GraphHopper, DEM .hgt)"]
    end

    subgraph SVC["Capa Service (Hardware Android API 26-35)"]
        FGS["WalkTrackingService (ForegroundService location|health)"]
        GPS["GpsLocationSource (Fused + fallback GNSS LocationManager)"]
        IMU["ImuSensorSource (SensorManager + FIFO Batching)"]
        TTS["OfflineTtsCoach (TTS local + AudioFocus Ducking)"]
    end

    UI --> VMS
    VMS --> DOMAIN
    VMS --> DATA
    FGS --> GPS
    FGS --> IMU
    FGS --> TTS
    GPS --> TEL
    IMU --> TEL
    TEL --> DB
    PRE --> TTS
    ML --> DB
    ML --> PRE
    ML --> RTG
    RTG --> OFF
    OVR --> DB
    AUD --> DB
    DB --> VMS
    DS --> VMS
    OFF --> MAP
    TEL --> MAP
```

### 1.1 Reglas de dependencia entre capas

- **`domain`**: Módulo Kotlin puro (sin imports de `android.*`). Garantiza pruebas unitarias ultrarrápidas en JVM para Kalman, RLS, LinUCB, PDR, histéresis de coaching y cálculo de tiempos con pendiente.
- **`data`**: Implementa los repositorios declarados en `domain`. Gestiona migraciones explícitas de Room, `DataStore`, indexación de audio y archivos cartográficos locales en `context.filesDir` / `noBackupFilesDir`.
- **`service`**: Aísla las diferencias de API (Android 8.0 a 15) de permisos, notificaciones persistentes, `ForegroundService`, batching de sensores y foco de audio.
- **`ui`**: Observa únicamente `StateFlow` inmutables; no llama directamente a `SensorManager`, Room ni `GraphHopper`. En modo interior sin GPS ni teselas, `SessionScreen` conmuta el mapa a un `Canvas` 2D relativo que dibuja la trayectoria PDR (`rel_x_m`, `rel_y_m`).

### 1.2 Árbol de paquetes Kotlin (`com.caminata`)

Diseñado para incorporar las Fases 2 y 3 añadiendo archivos/paquetes en lugar de mover código existente:

```text
com.caminata/
├── app/
│   ├── CaminataApplication.kt        # Inicialización Hilt y WorkManager
│   ├── MainActivity.kt               # Host Compose edge-to-edge y permisos
│   └── navigation/                   # NavHost tipado (Session, Explore, History, Audio)
├── di/
│   ├── DatabaseModule.kt             # Room + DAOs + DataStore
│   ├── SensorModule.kt               # Bindings GpsLocationSource, ImuSensorSource, TTS
│   ├── DomainModule.kt               # Casos de uso, RLS, LinUCB, Coaching
│   └── RoutingModule.kt              # GraphHopper, DEM, Overpass (Fase 3)
├── domain/
│   ├── model/                        # WalkSession, TrackPoint, WalkMode, KmSplit, AudioTrack
│   ├── repository/                   # Interfaces puras (SessionRepo, MlStateRepo, RouteRepo...)
│   ├── telemetry/
│   │   ├── KalmanFilter2D.kt         # Fase 1: suavizado ENU + rechazo Mahalanobis
│   │   ├── ElevationProcessor.kt     # Fase 1: fusión barómetro/DEM/GPS + histéresis
│   │   ├── StepDetector.kt           # Fase 3: filtro paso-banda + umbral adaptativo
│   │   ├── AhrsHeadingFilter.kt      # Fase 3: cuaterniones complementario/Madgwick
│   │   └── HybridPositionController.kt # Fase 3: fusión y conmutación GPS <-> PDR
│   ├── ml/
│   │   ├── IncrementalRlsModel.kt    # Fase 2: RLS/Ridge con factor de olvido
│   │   ├── StrideCalibrator.kt       # Fase 2/3: modelo incremental de zancada
│   │   ├── FatigueCurveAnalyzer.kt   # Fase 2: detección de k_drop por splits
│   │   └── LinUcbAudioBandit.kt      # Fase 2: Contextual Bandit Disjoint LinUCB
│   ├── prescription/
│   │   └── CoachingEngine.kt         # Fase 1 (reglas base) -> Fase 2 (ML + cooldown)
│   └── routing/
│       └── PersonalizedEtaEstimator.kt # Fase 3: Tobler prior + pesos RLS por pendiente
├── data/
│   ├── local/
│   │   ├── CaminataDatabase.kt       # Room schema v1 -> v2 -> v3
│   │   ├── dao/                      # SessionDao, TrackPointDao, MlDao, AudioDao, GeoDao
│   │   ├── entity/                   # Entidades SQLite documentadas en la sección 4
│   │   └── preferences/              # CaminataPreferences (DataStore Proto/Preferences)
│   ├── audio/                        # Fase 2: MediaStore scanner, ID3 TBPM, BPM worker
│   ├── map/                          # Fase 3: gestores .pmtiles/.mbtiles, GraphHopper, DEM .hgt
│   ├── remote/                       # Fase 3: OverpassApiClient (Retrofit/Ktor + timeout corto)
│   └── repository/                   # Implementaciones concretas de interfaces domain
├── service/
│   ├── WalkTrackingService.kt        # ForegroundService + WakeLock acotado + notificación
│   ├── GpsLocationSource.kt          # FusedLocationProviderClient + fallback GNSS puro
│   ├── ImuSensorSource.kt            # SensorManager 50 Hz con FIFO batching
│   ├── BleHeartRateSource.kt         # Opcional: GATT 0x180D (frecuencia cardíaca estándar)
│   └── OfflineTtsCoach.kt            # TextToSpeech local + AudioFocusRequest ducking
└── ui/
    ├── theme/                        # Material 3, contraste exterior alto, modo noche
    ├── session/                      # SessionScreen, LiveMetrics, PostSessionFeedbackSheet
    ├── explore/                      # ExploreMapScreen, MapLibreView, NearbyRoutesSheet
    ├── history/                      # HistoryAnalyticsScreen, SplitsChart, FatigueView
    ├── audio/                        # AudioCoachScreen, PlaylistCard, BpmTagEditor
    └── common/                       # RelativePdrCanvas, PermissionRationaleBanner
```

---

## 2. Gestión de Sensores, Batería y Ciclo de Vida en Segundo Plano (API 26–35)

### 2.1 Máquina de estados de una sesión

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> PRE_CHECK : Usuario inicia caminata
    PRE_CHECK --> TRACKING_GPS : GPS disponible y fix aceptable
    PRE_CHECK --> TRACKING_PDR : Modo interior o GPS desactivado
    TRACKING_GPS --> TRACKING_HYBRID_CALIBRATION : Ventana corta de calibración zancada
    TRACKING_HYBRID_CALIBRATION --> TRACKING_GPS : Ventana completada o accuracy degradada
    TRACKING_GPS --> TRACKING_PDR : Pérdida prolongada de fix GNSS
    TRACKING_PDR --> TRACKING_GPS : Recuperación de señal GPS limpia
    TRACKING_GPS --> PAUSED : Pausa manual o auto-pausa
    TRACKING_PDR --> PAUSED : Pausa manual
    PAUSED --> TRACKING_GPS : Reanudar con GPS
    PAUSED --> TRACKING_PDR : Reanudar sin GPS
    TRACKING_GPS --> POST_SESSION_FEEDBACK : Finalizar sesión
    TRACKING_PDR --> POST_SESSION_FEEDBACK : Finalizar sesión
    PAUSED --> POST_SESSION_FEEDBACK : Finalizar sesión
    POST_SESSION_FEEDBACK --> ML_INCREMENTAL_UPDATE : Guardar esfuerzo (1-5) y audio
    ML_INCREMENTAL_UPDATE --> IDLE : Modelos RLS/Zancada/LinUCB actualizados
```

> [!NOTE]
> La transición `ML_INCREMENTAL_UPDATE` se ejecuta en `Dispatchers.Default` inmediatamente tras el guardado transaccional en Room y tarda `< 5 ms` incluso en dispositivos de gama media, por lo que no requiere trabajos pesados en segundo plano ni reinicio de la app.

### 2.2 Estrategia de permisos escalonados por versión de Android

El servicio siempre se arranca desde una acción explícita del usuario en primer plano (`startForegroundService()`). Gracias a eso, en Android 10+ (API 29+) **no es necesario solicitar `ACCESS_BACKGROUND_LOCATION` permanente** mientras exista la notificación activa de seguimiento, lo cual reduce drásticamente el rechazo del usuario y evita auditorías innecesarias.

| Nivel de API | Permiso / Declaración | Uso en Caminata | Fallback si el usuario deniega |
| :--- | :--- | :--- | :--- |
| **API 26+** | `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | Tracking GPS y calibración de zancada | Permite usar solo modo PDR sin GPS |
| **API 26+** | `FOREGROUND_SERVICE` | Mantener viva la sesión con pantalla apagada | Sin servicio foreground no hay garantía en background |
| **API 26–32** | `READ_EXTERNAL_STORAGE` | Indexar audio local desde `MediaStore` | Desactiva escáner local; mantiene presets manuales |
| **API 29+** | `ACTIVITY_RECOGNITION` | Podómetro hardware (`TYPE_STEP_COUNTER`) de respaldo | Cae al detector inercial sobre acelerómetro |
| **API 31+** | `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN` (solo si activa reloj/banda) | Lectura opcional FC estándar BLE (`0x180D`) | Usa cadencia + esfuerzo percibido para Zona 2 |
| **API 33+** | `POST_NOTIFICATIONS` | Mostrar controles de pausa/parada y métricas en vivo | La sesión sigue viva, pero sin alertas visuales |
| **API 33+** | `READ_MEDIA_AUDIO` | Sustituye `READ_EXTERNAL_STORAGE` para música/podcasts | Igual que API 26–32 |
| **API 34+** | `FOREGROUND_SERVICE_LOCATION`, `FOREGROUND_SERVICE_HEALTH` | Atributos `foregroundServiceType="location|health"` | Declaración obligatoria para evitar `SecurityException` |

### 2.3 Estrategia de eficiencia energética y control de wake locks

1. **Muestreo GPS adaptativo**:
   - Modos **Entreno / Perder peso (`WEIGHT_LOSS`)** y **Subir la media (`PACE_PROGRESSION`)**: intervalo objetivo de `2 s` (`minUpdateIntervalMillis = 1_500`, `PRIORITY_HIGH_ACCURACY`).
   - Modo **Relajación (`RELAX`)**: intervalo adaptativo de `4–5 s` en tramos rectilíneos (baja a `2 s` si la velocidad angular estimada indica giro o cambio brusco de dirección).
   - **Auto-pausa opcional**: si la velocidad filtrada es `< 0.35 m/s` y el detector de pasos no registra pisadas durante `12 s`, conmuta temporalmente a muestreo relajado.
2. **Hardware FIFO Batching en modo PDR (Sin GPS)**:
   - Sensores `TYPE_LINEAR_ACCELERATION` (o `TYPE_ACCELEROMETER` si no hay virtual), `TYPE_GYROSCOPE` y `TYPE_MAGNETIC_FIELD` registrados a `50 Hz` (`samplingPeriodUs = 20_000`).
   - Con pantalla apagada se activa `maxReportLatencyUs = 1_000_000` (1 segundo de lote en el FIFO del Sensor Hub), evitando despertar la CPU principal 50 veces por segundo y reduciendo el consumo de batería entre un 40% y un 65% frente a entrega inmediata.
   - Al encender la pantalla o entrar en `onFlush()`, se hace `sensorManager.flush(listener)` para refrescar la gráfica sin latencia.
3. **WakeLock estrictamente acotado**:
   - `PowerManager.PARTIAL_WAKE_LOCK` adquirido exclusivamente al entrar en `TRACKING_GPS`, `TRACKING_PDR` o `TRACKING_HYBRID_CALIBRATION`, y liberado en `PAUSED`, `IDLE` y `onDestroy()` (con timeout de seguridad de 4 horas renovable solo si hay movimiento real).
4. **Ventanas oportunistas de calibración híbrida**:
   - En caminatas con GPS, el IMU no permanece encendido el 100% del tiempo si no aporta valor: se abre una **ventana de calibración híbrida** de `90 s` al inicio (cuando la señal GPS es buena) y ventanas de `45 s` cada `10 min` o cuando cambia la banda de cadencia en `±10 pasos/min`, alimentando al `StrideCalibrator`.
5. **TTS offline y Audio Ducking**:
   - `OfflineTtsCoach` solicita foco transitorio con `AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)` antes de hablar y lo libera en `UtteranceProgressListener.onDone()`, atenuando limpiamente la música o podcast del usuario sin cortarlos.
   - Comprobación inicial de voz local (`voice.isNetworkConnectionRequired == false`) para garantizar cero fallos offline.

---

## 3. Diseño Matemático y Algorítmico de los Motores Offline (`domain`)

Todos los modelos viven en Kotlin puro usando aritmética `Double` en arreglos planos (`DoubleArray`) sin librerías externas pesadas (no se requiere TFLite ni ONNX Runtime para matrices `7 × 7`).

### 3.1 Suavizado GPS (Filtro de Kalman 2D ENU) y Desnivel

Las coordenadas geográficas `(lat, lon)` se proyectan al plano tangente local **ENU** (East-North-Up) respecto al primer fix válido `(lat₀, lon₀)` usando radio terrestre medio $R_E = 6\,371\,000\text{ m}$:

$$p_x = (\text{lon} - \text{lon}_0)\frac{\pi}{180} R_E \cos\!\left(\text{lat}_0 \frac{\pi}{180}\right), \qquad p_y = (\text{lat} - \text{lat}_0)\frac{\pi}{180} R_E$$

**Estado cinemático de velocidad constante**:

$$\mathbf{x}_k = \begin{bmatrix} p_x \\ p_y \\ v_x \\ v_y \end{bmatrix}, \qquad \mathbf{F}(\Delta t) = \begin{bmatrix} 1 & 0 & \Delta t & 0 \\ 0 & 1 & 0 & \Delta t \\ 0 & 0 & 1 & 0 \\ 0 & 0 & 0 & 1 \end{bmatrix}, \qquad \mathbf{H} = \begin{bmatrix} 1 & 0 & 0 & 0 \\ 0 & 1 & 0 & 0 \end{bmatrix}$$

La covarianza de medición se adapta dinámicamente al error horizontal reportado por el receptor GNSS (`accuracyMeters`, acotado en `[3 m, 50 m]`):

$$\mathbf{R}_k = \sigma_k^2 \mathbf{I}_2, \qquad \sigma_k = \max(3.0, \min(50.0, \text{accuracy}_k))$$

**Rechazo de rebotes urbanos (Distance Gating de Mahalanobis)**: antes de aplicar la actualización, se evalúa la innovación $\mathbf{y}_k = \mathbf{z}_k - \mathbf{H}\hat{\mathbf{x}}_{k|k-1}$ y su covarianza $\mathbf{S}_k = \mathbf{H}\mathbf{P}_{k|k-1}\mathbf{H}^T + \mathbf{R}_k$:

$$d_M^2 = \mathbf{y}_k^T \mathbf{S}_k^{-1} \mathbf{y}_k$$

- Si $d_M^2 > 13.82$ (percentil 99.9% de $\chi^2_2$), la lectura se descarta como salto espurio (solo se registra con `rejected_as_outlier = true` para depuración) y se mantiene la predicción. Tras 3 descartes consecutivos, el filtro reinicia suavemente la covarianza para no quedar anclado en una posición obsoleta al salir de un túnel.

**Cálculo de desnivel acumulado (fusión vertical con banda muerta)**:
1. **Jerarquía de fuente**: `TYPE_PRESSURE` (barómetro calibrado con la primera altitud GPS/DEM válida) > altitud `DEM .hgt` (Fase 3) > altitud `GPS` filtrada por paso bajo.
2. **Histeresis vertical (`±2.5 m`)**: solo se acumula `elevation_gain_m` o `elevation_loss_m` cuando la diferencia respecto al último extremo confirmado supera `2.5 m`, evitando que el ruido barométrico o GPS infle artificialmente el desnivel en terreno llano.

### 3.2 Aprendizaje Incremental Biométrico y de Ritmo (RLS / Ridge con Factor de Olvido)

Se mantienen dos modelos ligeros desacoplados con la misma clase `IncrementalRlsModel(dim = 7)`:
- **Modelo de esfuerzo percibido** ($\hat{e} \in [1, 5]$): predice el coste fisiológico en una cadencia/pendiente dadas.
- **Modelo de velocidad sostenible** ($\hat{v}$ en `m/s`): alimenta directamente el estimador de tiempos en mapa (Fase 3).

**Vector de características normalizadas**:

$$\mathbf{x}_t = \begin{bmatrix} 1 & \text{cadencia}_{\text{norm}} & g & g^2 & \text{fatiga}_{7d} & \text{km}_{\text{acum}} & \text{hr}_{\text{ratio}} \end{bmatrix}^T$$

- `cadencia_norm`: `(cadenceSpm - 110.0) / 25.0`.
- `g`: pendiente decimal acotada en `[-0.25, +0.25]`.
- `g^2`: penalización no lineal para subidas o bajadas pronunciadas.
- `fatiga_7d`: volumen ponderado exponencialmente de los últimos 7 días (distancia × esfuerzo / umbral base).
- `km_acum`: kilómetros recorridos en la sesión actual normalizados (`/ 10.0`).
- `hr_ratio`: `hr / hr_max` si hay sensor BLE; en caso contrario se imputa a `0.0` (con máscara binaria o media aprendida para no sesgar el sesgo).

**Inicialización Ridge** (regularización prior $\alpha = 1.0$) y **actualización recursiva en $\mathcal{O}(d^2)$** (`< 1 ms` para $d=7$, 49 multiplicaciones por observación):

$$\mathbf{P}_0 = \alpha^{-1}\mathbf{I}_d, \qquad \mathbf{k}_t = \frac{\mathbf{P}_{t-1}\mathbf{x}_t}{\lambda + \mathbf{x}_t^T \mathbf{P}_{t-1}\mathbf{x}_t}$$

$$\mathbf{w}_t = \mathbf{w}_{t-1} + \mathbf{k}_t \left(y_t - \mathbf{x}_t^T \mathbf{w}_{t-1}\right), \qquad \mathbf{P}_t = \frac{1}{\lambda}\left(\mathbf{I}_d - \mathbf{k}_t \mathbf{x}_t^T\right)\mathbf{P}_{t-1}$$

- **Factor de olvido**: $\lambda \in [0.96, 0.99]$ (por defecto `0.98`, equivalente a una ventana efectiva de ~50 actualizaciones de splits/sesiones), permitiendo que el modelo se adapte conforme mejora la forma física del usuario.
- **Estabilidad numérica**: tras cada paso se simetriza $\mathbf{P}_t \leftarrow \frac{1}{2}(\mathbf{P}_t + \mathbf{P}_t^T)$ y se limita la traza mínima/máxima para evitar explosión de covarianza (*covariance wind-up*) cuando se camina siempre en el mismo terreno llano.

**Reglas de prescripción por objetivo (`CoachingEngine`)**:

| Objetivo (`WalkMode`) | Condición objetivo | Lógica de alertas TTS offline |
| :--- | :--- | :--- |
| **`WEIGHT_LOSS`** (Perder peso) | Zona 2 estimada: esfuerzo predicho $\hat{e} \in [2.5, 3.3]$ (o 60–70% FCmáx si hay sensor BLE) | Evalúa media móvil de `30 s`; avisa solo si sale de la banda con histéresis `±0.25` y **cooldown mínimo de `90 s`** entre avisos |
| **`PACE_PROGRESSION`** (Subir la media) | Analiza `walk_km_splits` recientes para detectar el kilómetro crítico de fatiga $k_{\text{drop}}$ (caída de ritmo `> 8%` respecto a la mediana de los primeros km) | Propone **negative splits** (inicio conservador `-5%`, progresión tras $k_{\text{drop}} - 1$) o intervalos de caminata rápida (`2 min` rápido / `2 min` recuperación) |
| **`RELAX`** (Relajación / Desestrés) | Duración y constancia a cadencia baja cómoda (`90–108 spm`) | **Silencio total de alertas de rendimiento**; en mapas prioriza pendientes máximas `< 5%` |

### 3.3 PDR Sin GPS y Calibración Automática de Zancada

1. **Detección de pisada (`StepDetector`)**:
   - Magnitud de aceleración lineal $a(t) = \sqrt{a_x^2 + a_y^2 + a_z^2}$.
   - Filtro paso-banda IIR Butterworth de 2.º orden en `[0.8 Hz, 3.5 Hz]` (cubre cadencias desde `48` hasta `210 pasos/min`).
   - Umbral dinámico basado en la envolvente pico-valle de los últimos `2 s` y **periodo refractario de `280 ms`** para evitar dobles conteos por vibración en el bolsillo.
   - Si el teléfono dispone de `TYPE_STEP_DETECTOR` hardware y el permiso `ACTIVITY_RECOGNITION`, se usa como validación cruzada en segundo plano.
2. **Rumbo (`AhrsHeadingFilter`)**:
   - Fusión en cuaterniones mediante filtro complementario/Madgwick alimentado por giroscopio (`50 Hz`), vector de gravedad del acelerómetro y magnetómetro compensado por inclinación (*tilt-compensated*).
   - **Rechazo de interferencia magnética**: si $\|\mathbf{m}\|$ se desvía `> 15%` del campo magnético nominal calibrado (p. ej. al pasar junto a ascensores, vigas de acero o coches), la ganancia de corrección magnética baja a `0` temporalmente y el rumbo se propaga solo con giroscopio hasta recuperar estabilidad.
   - Desplazamiento incremental por cada paso $s$ con rumbo $\psi_s$:
     $$x_s = x_{s-1} + L_{\text{step}}(f_s, \sigma_{a,s}) \sin(\psi_s), \qquad y_s = y_{s-1} + L_{\text{step}}(f_s, \sigma_{a,s}) \cos(\psi_s)$$
3. **Calibración automática de longitud de zancada (`StrideCalibrator`)**:
   - Se entrena automáticamente con una instancia RLS de dimensión `3` usando solo **tramos GPS limpios**: `accuracy < 8.0 m`, duración `≥ 15 s`, `≥ 20 pasos`, y **índice de rectitud** (distancia neta / longitud acumulada) `> 0.92`.
   - Modelo lineal inspirado en Weinberg + frecuencia de paso:

$$L_{\text{step}}(f, \sigma_a) = \theta_0 + \theta_1 f + \theta_2 \sqrt{\sigma_a}$$

   - donde $f$ es la cadencia en pasos/segundo y $\sigma_a$ la varianza (o amplitud pico-valle) de la aceleración vertical dentro de la zancada.
   - **Arranque en frío (cold-start)**: antes de acumular tramos calibrados, usa $L_0 = 0.415 \times \text{estatura\_m}$ (por defecto `0.72 m` si el usuario no introduce su altura), y mezcla progresivamente el prior con el modelo RLS según disminuye la incertidumbre.

### 3.4 Recomendador de Música y Podcasts (Contextual Bandit Disjoint LinUCB)

En lugar de puntuar individualmente miles de archivos (lo que dispersaría los datos), el algoritmo opera sobre **brazos / clústeres de audio** `a ∈ A` definidos por `(categoría, banda_BPM/ritmo)` — por ejemplo: `MUSIC_100_115`, `MUSIC_116_128`, `MUSIC_129_142`, `MUSIC_143_PLUS`, `PODCAST_VOICE`, `AMBIENT_NATURE`.

- **Vector de contexto** $\mathbf{c}_t \in \mathbb{R}^6$: `[1, is_weight_loss, is_pace_prog, is_relax, fatiga_7d, duracion_prevista_norm]`.
- **Puntuación UCB** por cada brazo `a` con matriz de diseño $\mathbf{A}_a \in \mathbb{R}^{6 \times 6}$ (iniciada en $\mathbf{I}_6$) y vector $\mathbf{b}_a \in \mathbb{R}^6$:

$$\hat{\boldsymbol{\theta}}_a = \mathbf{A}_a^{-1}\mathbf{b}_a, \qquad p_{t,a} = \hat{\boldsymbol{\theta}}_a^T \mathbf{c}_t + \alpha_{\text{ucb}}\sqrt{\mathbf{c}_t^T \mathbf{A}_a^{-1}\mathbf{c}_t}$$

- **Selección de pistas dentro del brazo ganador**:
  - En modos `WEIGHT_LOSS` y `PACE_PROGRESSION`, se añade una bonificación de *matching* armónico cuando `BPM` está a `±6%` de `1×` o `0.5×` la cadencia objetivo.
  - En modo `RELAX`, se priorizan `PODCAST_VOICE` / `AMBIENT_NATURE` o pistas de menor BPM evitando repetición reciente (filtro de enfriamiento de últimas 3 sesiones).
- **Recompensa compuesta** $r_t \in [0, 1]$ al cerrar la caminata:

$$r_t = 0.7 \times \frac{\text{rating} - 1}{4} + 0.3 \times \left(0.6 \times \text{completion\_ratio} + 0.4 \times \text{cadence\_adherence}\right)$$

- **Actualización tras la sesión**:
  $$\mathbf{A}_a \leftarrow \mathbf{A}_a + \mathbf{c}_t \mathbf{c}_t^T, \qquad \mathbf{b}_a \leftarrow \mathbf{b}_a + r_t \mathbf{c}_t$$

---

## 4. Modelo de Datos Completo en Room / SQLite (Fases 1 a 3)

El esquema nace preparado para evolucionar mediante migraciones aditivas estrictas (`v1 -> v2 -> v3`) sin perder jamás el histórico de caminatas del usuario.

```mermaid
erDiagram
    user_profile ||--o{ walk_sessions : "realiza"
    walk_sessions ||--o{ walk_track_points : "contiene"
    walk_sessions ||--o{ walk_km_splits : "resume"
    walk_sessions ||--o{ session_audio_events : "reproduce"
    audio_tracks ||--o{ session_audio_events : "seleccionada_en"
    offline_regions ||--o{ cached_routes_pois : "agrupa"

    user_profile {
        int id PK
        real height_cm
        real weight_kg
        int age_years
        int max_hr_bpm
        string preferred_mode
        int preferred_tts_interval_sec
        long updated_at_ms
    }

    walk_sessions {
        string session_id PK
        int profile_id FK
        string mode
        string tracking_source
        long start_time_ms
        long end_time_ms
        real total_distance_m
        int moving_duration_sec
        real avg_cadence_spm
        real elevation_gain_m
        real elevation_loss_m
        int perceived_effort
        int audio_rating
        real fatigue_7d_snapshot
        string notes
    }

    walk_track_points {
        long point_id PK
        string session_id FK
        long timestamp_ms
        string source
        real lat
        real lon
        real accuracy_m
        real rel_x_m
        real rel_y_m
        real speed_mps
        real altitude_m
        real heading_deg
        int cadence_spm
        int heart_rate_bpm
        int rejected_outlier
    }

    walk_km_splits {
        long split_id PK
        string session_id FK
        int km_index
        int duration_sec
        real avg_speed_mps
        real avg_cadence_spm
        real elev_gain_m
        real elev_loss_m
        real avg_grade
        int avg_hr_bpm
    }

    ml_model_states {
        string model_key PK
        int schema_version
        int feature_dim
        real forgetting_factor
        blob weights_bytes
        blob cov_matrix_bytes
        blob extra_stats_bytes
        int update_count
        long last_updated_ms
    }

    audio_tracks {
        string track_id PK
        string media_uri
        string title
        string artist
        int duration_sec
        string category
        int bpm
        string bpm_source
        string arm_bucket
        int user_excluded
        long last_played_ms
    }

    session_audio_events {
        long event_id PK
        string session_id FK
        string track_id FK
        string arm_bucket
        blob context_vec_bytes
        real completion_ratio
        real cadence_adherence
        real computed_reward
        long started_at_ms
    }

    offline_regions {
        string region_id PK
        string display_name
        real min_lat
        real min_lon
        real max_lat
        real max_lon
        string pmtiles_path
        string graphhopper_dir
        string dem_dir
        long size_bytes
        long installed_at_ms
    }

    cached_routes_pois {
        string poi_id PK
        string region_id FK
        string poi_type
        string name
        real lat
        real lon
        int lat_bucket
        int lon_bucket
        real est_distance_m
        string source
        string geometry_geojson
        long cached_at_ms
        long expires_at_ms
    }
```

### 4.1 Especificación detallada de tablas, índices y claves

#### Fase 1 — Núcleo de Telemetría (`Database v1`)

1. **`user_profile`** (fila singleton `id = 1`)
   - Columnas: `id` (`INTEGER PK`), `height_cm` (`REAL NOT NULL DEFAULT 170.0`), `weight_kg` (`REAL NULL`), `age_years` (`INTEGER NULL`), `max_hr_bpm` (`INTEGER NULL`), `preferred_mode` (`TEXT NOT NULL DEFAULT 'WEIGHT_LOSS'`), `preferred_tts_interval_sec` (`INTEGER NOT NULL DEFAULT 180`), `updated_at_ms` (`INTEGER NOT NULL`).
   - Propósito: arranque en frío de longitud de zancada (`0.415 × height_cm`), cálculo opcional de Zona 2 por FC y preferencias base.

2. **`walk_sessions`**
   - Columnas: `session_id` (`TEXT PK`, UUIDv4), `profile_id` (`INTEGER NOT NULL FK -> user_profile.id`), `mode` (`TEXT NOT NULL`: `WEIGHT_LOSS | PACE_PROGRESSION | RELAX`), `tracking_source` (`TEXT NOT NULL`: `GPS | PDR | HYBRID`), `start_time_ms` (`INTEGER NOT NULL`), `end_time_ms` (`INTEGER NULL`), `total_distance_m` (`REAL NOT NULL DEFAULT 0`), `moving_duration_sec` (`INTEGER NOT NULL DEFAULT 0`), `avg_cadence_spm` (`REAL NOT NULL DEFAULT 0`), `elevation_gain_m` (`REAL NOT NULL DEFAULT 0`), `elevation_loss_m` (`REAL NOT NULL DEFAULT 0`), `perceived_effort` (`INTEGER NULL`, `1..5`), `audio_rating` (`INTEGER NULL`, `1..5`), `fatigue_7d_snapshot` (`REAL NOT NULL DEFAULT 0`), `notes` (`TEXT NULL`).
   - Índices: `idx_sessions_start_time (start_time_ms DESC)`, `idx_sessions_mode_time (mode, start_time_ms DESC)`.

3. **`walk_track_points`**
   - Columnas: `point_id` (`INTEGER PK AUTOINCREMENT`), `session_id` (`TEXT NOT NULL FK -> walk_sessions.session_id ON DELETE CASCADE`), `timestamp_ms` (`INTEGER NOT NULL`), `source` (`TEXT NOT NULL`: `GPS | PDR | HYBRID`), `lat` (`REAL NULL`), `lon` (`REAL NULL`), `accuracy_m` (`REAL NULL`), `rel_x_m` (`REAL NOT NULL`), `rel_y_m` (`REAL NOT NULL`), `speed_mps` (`REAL NOT NULL`), `altitude_m` (`REAL NULL`), `heading_deg` (`REAL NULL`), `cadence_spm` (`INTEGER NULL`), `heart_rate_bpm` (`INTEGER NULL`), `rejected_outlier` (`INTEGER NOT NULL DEFAULT 0`).
   - Índices: `idx_points_session_time (session_id, timestamp_ms ASC)`.
   - Decisión clave: `lat`/`lon` son **anulables** desde el día 1 y `rel_x_m`/`rel_y_m` siempre existen (en GPS se guardan en ENU respecto al inicio; en PDR vienen del integrador inercial). Así el almacenamiento, el renderizado dual y las exportaciones no cambian al llegar la Fase 3.

4. **`walk_km_splits`**
   - Columnas: `split_id` (`INTEGER PK AUTOINCREMENT`), `session_id` (`TEXT NOT NULL FK -> walk_sessions.session_id ON DELETE CASCADE`), `km_index` (`INTEGER NOT NULL`, 1-based), `duration_sec` (`INTEGER NOT NULL`), `avg_speed_mps` (`REAL NOT NULL`), `avg_cadence_spm` (`REAL NOT NULL`), `elev_gain_m` (`REAL NOT NULL`), `elev_loss_m` (`REAL NOT NULL`), `avg_grade` (`REAL NOT NULL`), `avg_hr_bpm` (`INTEGER NULL`).
   - Índices: `idx_splits_session_km (session_id, km_index ASC)` (UNIQUE).
   - Propósito: permite entrenar RLS y calcular la curva de fatiga $k_{\text{drop}}$ en milisegundos sin escanear decenas de miles de filas de `walk_track_points`.

#### Fase 2 — Cerebro ML y Audio (`Database v2`)

5. **`ml_model_states`**
   - Columnas: `model_key` (`TEXT PK`, ej. `rls_effort_v1`, `rls_speed_v1`, `stride_rls_v1`, `bandit_MUSIC_116_128_v1`), `schema_version` (`INTEGER NOT NULL`), `feature_dim` (`INTEGER NOT NULL`), `forgetting_factor` (`REAL NULL`), `weights_bytes` (`BLOB NOT NULL`, IEEE-754 little-endian `DoubleArray`), `cov_matrix_bytes` (`BLOB NOT NULL`, matriz $\mathbf{P}$ o $\mathbf{A}^{-1}$), `extra_stats_bytes` (`BLOB NULL`, vector $\mathbf{b}$, medias/desviaciones o snapshot previo para *rollback*), `update_count` (`INTEGER NOT NULL DEFAULT 0`), `last_updated_ms` (`INTEGER NOT NULL`).
   - Propósito: persistencia compacta (`< 1 KB` por modelo), versionada y reversible (un botón de *Resetear aprendizaje* borra únicamente estas filas sin tocar el historial).

6. **`audio_tracks`**
   - Columnas: `track_id` (`TEXT PK`, hash estable o `MediaStore._ID`), `media_uri` (`TEXT NOT NULL`), `title` (`TEXT NOT NULL`), `artist` (`TEXT NULL`), `duration_sec` (`INTEGER NOT NULL`), `category` (`TEXT NOT NULL`: `MUSIC | PODCAST | AMBIENT`), `bpm` (`INTEGER NULL`), `bpm_source` (`TEXT NOT NULL`: `ID3_TAG | PCM_AUTO | USER_MANUAL | UNKNOWN`), `arm_bucket` (`TEXT NOT NULL`), `user_excluded` (`INTEGER NOT NULL DEFAULT 0`), `last_played_ms` (`INTEGER NULL`).
   - Índices: `idx_audio_cat_bpm (category, bpm)`, `idx_audio_arm (arm_bucket, user_excluded)`.
   - Flujo de indexación BPM: `MediaStore` + lectura de etiqueta ID3 `TBPM` en segundos; para pistas sin etiqueta, un `Worker` (`WorkManager`) en carga/inactividad decodifica una ventana central de `30 s` a PCM mono `11 kHz` y estima el BPM por autocorrelación de energía de *onsets*.

7. **`session_audio_events`**
   - Columnas: `event_id` (`INTEGER PK AUTOINCREMENT`), `session_id` (`TEXT NOT NULL FK -> walk_sessions.session_id ON DELETE CASCADE`), `track_id` (`TEXT NOT NULL FK -> audio_tracks.track_id ON DELETE CASCADE`), `arm_bucket` (`TEXT NOT NULL`), `context_vec_bytes` (`BLOB NOT NULL`), `completion_ratio` (`REAL NOT NULL DEFAULT 0`), `cadence_adherence` (`REAL NOT NULL DEFAULT 0`), `computed_reward` (`REAL NULL`), `started_at_ms` (`INTEGER NOT NULL`).
   - Índices: `idx_audio_events_session (session_id)`.

#### Fase 3 — Cartografía Offline y Rutas Cercanas (`Database v3`)

8. **`offline_regions`**
   - Columnas: `region_id` (`TEXT PK`), `display_name` (`TEXT NOT NULL`), `min_lat` / `min_lon` / `max_lat` / `max_lon` (`REAL NOT NULL`), `pmtiles_path` (`TEXT NULL`), `graphhopper_dir` (`TEXT NULL`), `dem_dir` (`TEXT NULL`), `size_bytes` (`INTEGER NOT NULL DEFAULT 0`), `installed_at_ms` (`INTEGER NOT NULL`).

9. **`cached_routes_pois`**
   - Columnas: `poi_id` (`TEXT PK`, ej. `osm_way_123456`), `region_id` (`TEXT NULL FK -> offline_regions.region_id ON DELETE SET NULL`), `poi_type` (`TEXT NOT NULL`: `HIKING_ROUTE | PARK | GREENWAY | VIEWPOINT | WATER`), `name` (`TEXT NOT NULL`), `lat` (`REAL NOT NULL`), `lon` (`REAL NOT NULL`), `lat_bucket` (`INTEGER NOT NULL`, `floor(lat * 100)` ~ 1.1 km), `lon_bucket` (`INTEGER NOT NULL`, `floor(lon * 100)`), `est_distance_m` (`REAL NULL`), `source` (`TEXT NOT NULL`: `OVERPASS_CACHE | LOCAL_INDEX`), `geometry_geojson` (`TEXT NULL`), `cached_at_ms` (`INTEGER NOT NULL`), `expires_at_ms` (`INTEGER NULL`).
   - Índices: `idx_poi_spatial (lat_bucket, lon_bucket, poi_type)`.
   - Propósito: la búsqueda por rejilla de buckets permite consultar POIs y rutas en un radio de `3–5 km` con un `WHERE lat_bucket BETWEEN ? AND ? AND lon_bucket BETWEEN ? AND ?` en `< 5 ms` usando SQLite estándar, sin requerir compilar la extensión `R*Tree` en Android.

> [!TIP]
> Para mantener un tamaño de base de datos muy contenido tras años de uso, la exportación a GPX/GeoJSON se genera bajo demanda a partir de `walk_track_points` y se puede aplicar opcionalmente una política de simplificación Douglas-Peucker (`ε = 1.5 m`) a sesiones antiguas mayores de 180 días.

---

## 5. Mapas Offline, Enrutamiento con Desnivel y Rutas Cercanas (Fase 3)

La arquitectura separa deliberadamente la **capa de renderizado visual** del **motor de cálculo topológico**, evitando acoplar la lógica de tiempos o pendientes a los tiles gráficos.

```mermaid
flowchart LR
    USER["Usuario marca destino o ruta circular"] --> GH["GraphHopper Embebido (Perfil foot custom)"]
    DEM["Malla DEM (.hgt SRTM / Copernicus)"] --> GH
    GH --> POLY["Polilínea + Elevación muestreada cada 50 m"]
    POLY --> ETA["PersonalizedEtaEstimator"]
    RLS["Modelo RLS Velocidad (ml_model_states)"] --> ETA
    FAT["Fatiga últimos 7 días (walk_sessions)"] --> ETA
    ETA --> OUT["Salida multi-modo: Entreno 28 min / Relax 39 min"]

    subgraph RENDER["Renderizado Offline (UI)"]
        PMT["Teselas Vectoriales (.pmtiles / .mbtiles)"] --> MLN["MapLibre Native + style.json local"]
        POLY --> MLN
    end

    subgraph NEARBY["Rutas Cercanas Interesantes"]
        CHK["Check activado"] --> NET{"¿Conexión puntual?"}
        NET -- "Sí" --> OVP["Overpass API (route=foot, hiking, park, viewpoint)"]
        OVP --> CACHE["Caché Room (cached_routes_pois)"]
        NET -- "No" --> IDX["Índice espacial local (lat_bucket, lon_bucket)"]
        CACHE --> GH
        IDX --> GH
    end
```

### 5.1 Estimación personalizada de tiempos con pendiente

Para cualquier trazado generado por GraphHopper o importado en GPX:
1. Se remuestrea la polilínea en segmentos de longitud fija $\Delta d_i \approx 50\text{ m}$, obteniendo la elevación $z_i$ desde la malla `DEM` local (interpolación bilineal) y la pendiente $g_i = (z_{i+1} - z_i) / \Delta d_i$.
2. Como **prior físico** (arranque en frío o pendientes extremas poco vistas por el RLS), se emplea la función de caminata de **Tobler**:
   $$v_{\text{tobler}}(g) = \frac{6}{3.6} \exp\!\left(-3.5 \, \left|g + 0.05\right|\right)\text{ [m/s]}$$
3. Cuando `rls_speed_v1` tiene suficientes observaciones (`update_count ≥ 10`), la velocidad estimada mezcla ambos mundos con peso de confianza $\beta = \min(1.0, N / 30)$:
   $$\hat{v}_i(\text{modo}) = (1 - \beta)\, s_{\text{modo}}\, v_{\text{tobler}}(g_i) + \beta\, \mathbf{w}_v^T \mathbf{x}_i(\text{modo})$$
   donde `s_modo` escala el ritmo base en frío (`1.12` Entreno / `1.0` Zona 2 / `0.80` Relax).
4. El tiempo total es $\sum_i \Delta d_i / \max(0.45, \hat{v}_i)$. Se presenta simultáneamente por objetivo (p. ej., **`28 min` Entreno · `33 min` Zona 2 · `39 min` Relax**).

### 5.2 Rutas cercanas interesantes (Dual Online Puntual / 100% Offline)

- **Con conexión puntual (Overpass API)**: consulta ligera HTTP `GET/POST` con timeout estricto de `8 s` y filtro por radio (`2–5 km`) para `relation["route"~"foot|hiking"]`, `way["leisure"="park"]`, `node["tourism"="viewpoint"]` y `way["highway"="path"]["name"]`. El resultado se normaliza y guarda en `cached_routes_pois` con caducidad de 30 días.
- **100% offline**: consulta `cached_routes_pois` usando los buckets espaciales (`lat_bucket`, `lon_bucket`) para localizar parques, vías verdes y miradores pre-indexados del paquete regional. Luego invoca a **GraphHopper** con un perfil personalizado (`round_trip` o ruta por puntos de paso) que:
  - Penaliza `primary`, `secondary`, `trunk` y aceras ruidosas.
  - Bonifica `footway`, `path`, `track`, `cycleway` segregados y cercanía a `park`/`forest`.
  - En modo `RELAX`, aplica penalización fuerte a pendientes absolutas `> 5%`.

---

## 6. Hoja de Ruta de Implementación, Dependencias y Decisiones Abiertas

### 6.1 Stack de dependencias recomendado (compatible Min SDK 26 y JDK 17)

| Categoría | Librería | Notas de compatibilidad / tamaño |
| :--- | :--- | :--- |
| **Core & UI** | Kotlin 2.x, Compose BOM, Material 3, Navigation Compose | Edge-to-edge API 26–35 |
| **Inyección DI** | Hilt + KSP | KSP evita la lentitud de KAPT |
| **Persistencia** | Room (SQLite + KSP), Jetpack DataStore | Migraciones explícitas exportadas (`exportSchema = true`) |
| **Background / Jobs** | Coroutines, `WorkManager` | `WorkManager` exclusivo para escaneo PCM de BPM en carga |
| **Ubicación** | `play-services-location` (con wrapper fallback a `LocationManager`) | Ver decisión abierta n.º 1 |
| **Mapas (F1→F3)** | MapLibre Native Android | Soporta `.mbtiles` nativamente y `.pmtiles` vía lector local |
| **Enrutamiento (F3)** | `graphhopper-core` (solo JVM, sin servidor web) | Empaquetar únicamente dependencias necesarias para reducir APK |
| **Pruebas** | JUnit 5 / JUnit 4, Turbine (`Flow`), Robolectric / Room in-memory | `domain` 100% cubierto en JVM puro |

### 6.2 Plan de entregas y criterios de verificación técnica

| Fase | Alcance principal | Criterios de verificación (Definition of Done) |
| :--- | :--- | :--- |
| **Fase 1: Core y Telemetría** | Proyecto Gradle + MVVM/Hilt, Room `v1`, `WalkTrackingService`, Kalman 2D + desnivel con histéresis, UI `SessionScreen` + `HistoryAnalyticsScreen`, TTS offline con *audio ducking*, MapLibre básico | - Sesión grabada 30 min con pantalla apagada sin pérdida de puntos.<br>- Tests JVM de `KalmanFilter2D` reduciendo error RMS frente a picos urbanos.<br>- `walk_km_splits` coherentes y TTS sin cortar música en pruebas manuales. |
| **Fase 2: Cerebro ML y Audio** | Migración Room `v2`, `IncrementalRlsModel`, `FatigueCurveAnalyzer`, `CoachingEngine` completo, `LocalAudioScanner` (ID3 + BPM worker), `LinUcbAudioBandit`, hoja post-sesión rápida | - Actualización RLS en `< 5 ms` y persistencia reversible en `ml_model_states`.<br>- Detección verificada de $k_{\text{drop}}$ sobre splits sintéticos.<br>- Sugerencias LinUCB convergentes hacia el modo elegido tras 10 simulaciones. |
| **Fase 3: Sin GPS y Rutas** | Migración Room `v3`, `StepDetector` + `AhrsHeadingFilter` + FIFO batching, `StrideCalibrator`, `RelativePdrCanvas`, `GraphHopper` + `DEM .hgt`, `PersonalizedEtaEstimator`, `OverpassApiClient` + índice espacial | - Error de distancia PDR `< 6%` en recorrido interior de 500 m tras calibración.<br>- Estimación de tiempo con desnivel diferenciando Entreno vs Relax offline.<br>- Generación de ruta circular offline evitando avenidas principales en `< 3 s`. |

> [!WARNING]
> **Riesgo principal de Fase 3**: El consumo de memoria de `GraphHopper` en Android puede dispararse si se carga un país entero. El diseño asume **paquetes regionales acotados** (provincia o comunidad, típicamente `50–250 MB` entre `.pmtiles` + grafo `foot` + `.hgt`), con **Contraction Hierarchies** o **LM (Landmarks)** ligeros para mantener el heap por debajo de `128 MB`.

### 6.3 Decisiones de diseño confirmadas

1. **Proveedor GPS principal (Confirmada)**: `FusedLocationProviderClient` (Play Services, mejor consumo y fusión automática de red/GNSS) con fallback automático a `LocationManager.GPS_PROVIDER` cuando Play Services no esté disponible o falle.
2. **Formato inicial de mapas offline (Confirmada)**: **`.pmtiles`** (soportado de forma nativa en MapLibre Native Android `11.11.0+` mediante el esquema `pmtiles://file://...`), acompañado de un estilo offline fallback embebido en `assets/` para visualizar trazados GeoJSON antes de importar un archivo regional.
3. **Soporte de frecuencia cardíaca BLE (`0x180D`) (Confirmada)**: interfaz `HeartRateSource` y columna `heart_rate_bpm` preparadas desde la **Fase 1** (`NoOpHeartRateSource`), difiriendo el lector BLE GATT a la **Fase 2** junto al motor ML.
