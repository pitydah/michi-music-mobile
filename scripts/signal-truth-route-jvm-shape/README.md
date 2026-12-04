# Signal Truth — prueba de contratos del observador con JVM aislada

Este directorio es **exclusivamente un harness de diagnóstico** bajo `scripts/`;
**no** forma parte de `player/src/main`, `player/src/test` ni del Android Gradle classpath.

Ejecute `bash scripts/verify_signal_truth_route_jvm_shape.sh` desde el checkout ya parcheado.
Requiere Kotlin (`kotlinc`, `kotlin`) y `kotlinx-coroutines-core-jvm.jar` instalado
junto a la distribución Kotlin. Compila las clases de producción
`AudioRouteObserver.kt` y `SignalTruthAudioRouteGenerationPolicy.kt` y la clase
**real del parche** `SignalTruthRouteObserverLifecycleTest.kt`. El harness da
sustitutos mínimos a las APIs Android, Robolectric, JUnit y MockK y ejecuta
cada test por reflexión.

**Alcance de evidencia:** detecta regresiones en la lógica de generaciones,
callbacks atrasados y liberación concurrente, y valida que la suite de pruebas
falle ante errores de hilos. **No utiliza `android.jar`, Robolectric ni MockK
auténticos.** La validación Android con SDK 36 y las 12 pruebas Robolectric
reales siguen `NOT_RUN` hasta que Gradle ejecute
`:player:testDebugUnitTest --tests org.michimusic.player.SignalTruthRouteObserverLifecycleTest`.
Estos dobles nunca deben copiarse al source set de Android ni considerarse
implementación de sus APIs privadas o físicas.
