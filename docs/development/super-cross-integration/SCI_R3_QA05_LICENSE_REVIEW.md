# SCI-R3 QA05 — Revisión técnica del SBOM F-Droid (entrada para aprobación del propietario)

- Estado QA05: **HUMAN_REVIEW_PENDING / BLOCKED_EXTERNAL** — no `VERIFIED`.
- Fuente del grafo: `fdroidReleaseRuntimeClasspath` resuelto en `952e663b8bb2691905632f123558e77d1469f79e`; sin cambios en archivos Gradle/dependencias desde entonces hasta `7c92cb53e8c3684d8849d6391e1af9e5f1c8c230`.
- Inventario resuelto: 284 componentes totales; 278 externos; 176 filas de artefacto con SHA-256 y bytes; 1.454 aristas; raíz `project :app`; todos los nodos alcanzables.
- Ledger borrador: 278/278 revisiones `decision=unreviewed`, `licenseExpression=""`, `evidence=""`; 102 componentes sin artefacto requieren `metadataOnly=true` explícito.
- `inventorySha256`: `51f738173b7ea072bd3e0531555f192611f14fb4cf22819d260e38096f369e43`.
- No se infiere ni inventa ninguna licencia desde el nombre de coordenada. La revisión humana independiente y la aprobación por coordenada siguen pendientes.

## Validación técnica CycloneDX 1.5 ejecutada

- Bundle oficial: repositorio `CycloneDX/specification`, tag `1.5.1`, commit `87bf83aa73cb3b1755ddd3d89f144353ab7beaf6`; descarga fijada por commit.
- SHA-256 fijados: `bom-1.5.schema.json` = `2d956c1d05c092695457a91f3b5c57c749793c013ec224a0935807cfc8ae4480`; `spdx.schema.json` = `4f6e2b05c05d26a4f2dc5879fbc2fca94b0a28db46289d0c51345621b71cfbfc`; `jsf-0.82.schema.json` = `8bae002c25e723db7ee1f26afde680ae1a2b1a8f6b4b4b0fd65dc3becb090aae`.
- Pruebas unitarias del verificador: `python3 -m unittest test_wave2_fdroid_inventory test_wave2_cyclonedx_schema` — 37 tests OK.
- Prueba de producto con ledger sintético solo para validar forma (todas las expresiones `MIT` y `metadataOnly` en componentes sin artefacto): `verify` + `cyclonedx` + `validate_bom` PASS; 278 componentes, 176 artefactos, BOM 283 componentes (sin raíz) y 284 entradas de dependencias.
- Controles negativos: ledger real UNREVIEWED rechazado; expresión SPDX inválida rechazada; BOM con `specVersion` distinto de 1.5 rechazado por el verificador; `bomFormat` ausente/destino inválido rechazado por el esquema oficial; hash de esquema alterado rechazado; referencias remotas bloqueadas.
- El BOM de producto **no** se exporta mientras el ledger real siga sin aprobación; la prueba sintética no acredita licencias ni autorización de distribución.

## Tabla de revisión por grupo Maven

| Grupo | Componentes | Artefactos | Metadata-only | Licencia declarada en ledger | Acción requerida |
|---|---:|---:|---:|---|---|
| io.ktor | 34 | 17 | 17 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.lifecycle | 21 | 15 | 6 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.kotlinx | 18 | 9 | 9 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.compose.ui | 14 | 7 | 7 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| io.coil-kt.coil3 | 12 | 6 | 6 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| io.insert-koin | 10 | 6 | 4 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.media3 | 9 | 9 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.room | 7 | 4 | 3 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.camera | 6 | 6 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.compose.material | 6 | 3 | 3 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.navigation | 6 | 3 | 3 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| co.touchlab | 6 | 3 | 3 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.androidx.lifecycle | 6 | 0 | 6 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.compose.ui | 6 | 0 | 6 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.savedstate | 5 | 3 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.kotlin | 5 | 3 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.compose.animation | 4 | 2 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.compose.foundation | 4 | 2 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.compose.runtime | 4 | 2 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.core | 4 | 4 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.paging | 4 | 2 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.sqlite | 4 | 2 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.activity | 3 | 3 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.annotation | 3 | 2 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.collection | 3 | 2 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.tracing | 3 | 2 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.guava | 3 | 3 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.appcompat | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.arch.core | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.compose.material3 | 2 | 1 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.concurrent | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.customview | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.emoji2 | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.fragment | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.vectordrawable | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.work | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.squareup.okhttp3 | 2 | 2 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.squareup.okio | 2 | 1 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.compose.animation | 2 | 0 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.compose.foundation | 2 | 0 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.compose.runtime | 2 | 0 | 2 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.autofill | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.camera.featurecombinationquery | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.camera.viewfinder | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.cardview | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.compose | 1 | 0 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.cursoradapter | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.drawerlayout | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.exifinterface | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.graphics | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.interpolator | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.loader | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.media | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.profileinstaller | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.recyclerview | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.resourceinspection | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.security | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.startup | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.versionedparcelable | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| androidx.viewpager | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.github.yarolegovich | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.accompanist | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.auto.value | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.code.findbugs | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.code.gson | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.crypto.tink | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.dagger | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.errorprone | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.j2objc | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| com.google.zxing | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| jakarta.inject | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| javax.inject | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| net.jthink | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.bouncycastle | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.checkerframework | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.androidx.savedstate | 1 | 0 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.compose.annotation-internal | 1 | 0 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jetbrains.compose.collection-internal | 1 | 0 | 1 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.jspecify | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |
| org.slf4j | 1 | 1 | 0 | AUSENTE / UNREVIEWED | Revisar POM/fuente de cada artefacto y aprobar o rechazar por coordenada |

## Tabla completa de coordenadas (entrada de revisión)

| Coordenada | Artefactos | Nombres de artefacto | Licencia declarada | Decisión del propietario |
|---|---:|---|---|---|
| `androidx.activity:activity-compose:1.10.1` | 1 | activity-compose-1.10.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.activity:activity-ktx:1.10.1` | 1 | activity-ktx-1.10.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.activity:activity:1.10.1` | 1 | activity-1.10.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.annotation:annotation-experimental:1.4.1` | 1 | annotation-experimental-1.4.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.annotation:annotation-jvm:1.9.1` | 1 | annotation-jvm-1.9.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.annotation:annotation:1.9.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.appcompat:appcompat-resources:1.7.1` | 1 | appcompat-resources-1.7.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.appcompat:appcompat:1.7.1` | 1 | appcompat-1.7.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.arch.core:core-common:2.2.0` | 1 | core-common-2.2.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.arch.core:core-runtime:2.2.0` | 1 | core-runtime-2.2.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.autofill:autofill:1.0.0` | 1 | autofill-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera.featurecombinationquery:featurecombinationquery:1.6.2` | 1 | featurecombinationquery-1.6.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera.viewfinder:viewfinder-core:1.5.1` | 1 | viewfinder-core-1.5.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera:camera-camera2-pipe:1.6.2` | 1 | camera-camera2-pipe-1.6.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera:camera-camera2:1.6.2` | 1 | camera-camera2-1.6.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera:camera-core:1.6.2` | 1 | camera-core-1.6.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera:camera-lifecycle:1.6.2` | 1 | camera-lifecycle-1.6.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera:camera-video:1.6.2` | 1 | camera-video-1.6.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.camera:camera-view:1.6.2` | 1 | camera-view-1.6.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.cardview:cardview:1.0.0` | 1 | cardview-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.collection:collection-jvm:1.5.0` | 1 | collection-jvm-1.5.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.collection:collection-ktx:1.5.0` | 1 | collection-ktx-1.5.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.collection:collection:1.5.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.animation:animation-android:1.8.1` | 1 | animation-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.animation:animation-core-android:1.8.1` | 1 | animation-core-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.animation:animation-core:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.animation:animation:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.foundation:foundation-android:1.8.1` | 1 | foundation-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.foundation:foundation-layout-android:1.8.1` | 1 | foundation-layout-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.foundation:foundation-layout:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.foundation:foundation:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material3:material3-android:1.3.2` | 1 | material3-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material3:material3:1.3.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material:material-icons-core-android:1.7.8` | 1 | material-icons-core-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material:material-icons-core:1.7.8` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material:material-icons-extended-android:1.7.8` | 1 | material-icons-extended-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material:material-icons-extended:1.7.8` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material:material-ripple-android:1.8.1` | 1 | material-ripple-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.material:material-ripple:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.runtime:runtime-android:1.8.1` | 1 | runtime-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.runtime:runtime-saveable-android:1.8.1` | 1 | runtime-saveable-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.runtime:runtime-saveable:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.runtime:runtime:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-android:1.8.1` | 1 | ui-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-geometry-android:1.8.1` | 1 | ui-geometry-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-geometry:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-graphics-android:1.8.1` | 1 | ui-graphics-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-graphics:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-text-android:1.8.1` | 1 | ui-text-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-text:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-tooling-preview-android:1.8.1` | 1 | ui-tooling-preview-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-tooling-preview:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-unit-android:1.8.1` | 1 | ui-unit-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-unit:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-util-android:1.8.1` | 1 | ui-util-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui-util:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose.ui:ui:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.compose:compose-bom:2025.05.00` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.concurrent:concurrent-futures-ktx:1.1.0` | 1 | concurrent-futures-ktx-1.1.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.concurrent:concurrent-futures:1.1.0` | 1 | concurrent-futures-1.1.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.core:core-backported-fixes:1.0.0` | 1 | core-backported-fixes-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.core:core-ktx:1.15.0` | 1 | core-ktx-1.15.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.core:core-viewtree:1.0.0` | 1 | core-viewtree-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.core:core:1.15.0` | 1 | core-1.15.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.cursoradapter:cursoradapter:1.0.0` | 1 | cursoradapter-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.customview:customview-poolingcontainer:1.0.0` | 1 | customview-poolingcontainer-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.customview:customview:1.0.0` | 1 | customview-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.drawerlayout:drawerlayout:1.0.0` | 1 | drawerlayout-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.emoji2:emoji2-views-helper:1.4.0` | 1 | emoji2-views-helper-1.4.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.emoji2:emoji2:1.4.0` | 1 | emoji2-1.4.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.exifinterface:exifinterface:1.4.2` | 1 | exifinterface-1.4.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.fragment:fragment-ktx:1.8.8` | 1 | fragment-ktx-1.8.8.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.fragment:fragment:1.8.8` | 1 | fragment-1.8.8.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.graphics:graphics-path:1.0.1` | 1 | graphics-path-1.0.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.interpolator:interpolator:1.0.0` | 1 | interpolator-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-common-java8:2.9.0` | 1 | lifecycle-common-java8-2.9.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-common-jvm:2.9.0` | 1 | lifecycle-common-jvm-2.9.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-common:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-livedata-core-ktx:2.9.0` | 1 | lifecycle-livedata-core-ktx-2.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-livedata-core:2.9.0` | 1 | lifecycle-livedata-core-2.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-livedata:2.9.0` | 1 | lifecycle-livedata-2.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-process:2.9.0` | 1 | lifecycle-process-2.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-runtime-android:2.9.0` | 1 | lifecycle-runtime-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-runtime-compose-android:2.9.0` | 1 | lifecycle-runtime-compose-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-runtime-compose:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-runtime-ktx-android:2.9.0` | 1 | lifecycle-runtime-ktx.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-runtime-ktx:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-runtime:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-service:2.9.0` | 1 | lifecycle-service-2.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-viewmodel-android:2.9.0` | 1 | lifecycle-viewmodel-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-viewmodel-compose-android:2.9.0` | 1 | lifecycle-viewmodel-compose-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.0` | 1 | lifecycle-viewmodel-ktx-2.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-viewmodel-savedstate-android:2.9.0` | 1 | lifecycle-viewmodel-savedstate-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-viewmodel-savedstate:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.lifecycle:lifecycle-viewmodel:2.9.0` | 1 | lifecycle-viewmodel-2.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.loader:loader:1.0.0` | 1 | loader-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-common:1.9.0` | 1 | media3-common-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-container:1.9.0` | 1 | media3-container-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-database:1.9.0` | 1 | media3-database-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-datasource:1.9.0` | 1 | media3-datasource-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-decoder:1.9.0` | 1 | media3-decoder-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-exoplayer:1.9.0` | 1 | media3-exoplayer-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-extractor:1.9.0` | 1 | media3-extractor-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-muxer:1.9.0` | 1 | media3-muxer-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media3:media3-session:1.9.0` | 1 | media3-session-1.9.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.media:media:1.7.0` | 1 | media-1.7.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.navigation:navigation-common-android:2.9.0` | 1 | navigation-common-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.navigation:navigation-common:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.navigation:navigation-compose-android:2.9.0` | 1 | navigation-compose-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.navigation:navigation-compose:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.navigation:navigation-runtime-android:2.9.0` | 1 | navigation-runtime-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.navigation:navigation-runtime:2.9.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.paging:paging-common-android:3.3.6` | 1 | paging-common-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.paging:paging-common:3.3.6` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.paging:paging-compose-android:3.3.6` | 1 | paging-compose-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.paging:paging-compose:3.3.6` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.profileinstaller:profileinstaller:1.4.1` | 1 | profileinstaller-1.4.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.recyclerview:recyclerview:1.3.2` | 1 | recyclerview-1.3.2.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.resourceinspection:resourceinspection-annotation:1.0.1` | 1 | resourceinspection-annotation-1.0.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.room:room-common-jvm:2.7.1` | 1 | room-common-jvm-2.7.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.room:room-common:2.7.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.room:room-ktx:2.7.1` | 1 | room-ktx-2.7.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.room:room-paging-android:2.7.1` | 1 | room-paging-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.room:room-paging:2.7.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.room:room-runtime-android:2.7.1` | 1 | room-runtime-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.room:room-runtime:2.7.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.savedstate:savedstate-android:1.3.0` | 1 | savedstate-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.savedstate:savedstate-compose-android:1.3.0` | 1 | savedstate-compose-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.savedstate:savedstate-compose:1.3.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.savedstate:savedstate-ktx:1.3.0` | 1 | savedstate-ktx-1.3.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.savedstate:savedstate:1.3.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.security:security-crypto:1.1.0-alpha06` | 1 | security-crypto-1.1.0-alpha06.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.sqlite:sqlite-android:2.5.0` | 1 | sqlite-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.sqlite:sqlite-framework-android:2.5.0` | 1 | sqlite-framework-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.sqlite:sqlite-framework:2.5.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.sqlite:sqlite:2.5.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.startup:startup-runtime:1.1.1` | 1 | startup-runtime-1.1.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.tracing:tracing-android:1.3.0` | 1 | tracing.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.tracing:tracing-ktx:1.3.0` | 1 | tracing-ktx-1.3.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.tracing:tracing:1.3.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.vectordrawable:vectordrawable-animated:1.1.0` | 1 | vectordrawable-animated-1.1.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.vectordrawable:vectordrawable:1.1.0` | 1 | vectordrawable-1.1.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.versionedparcelable:versionedparcelable:1.1.1` | 1 | versionedparcelable-1.1.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.viewpager:viewpager:1.0.0` | 1 | viewpager-1.0.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.work:work-runtime-ktx:2.10.0` | 1 | work-runtime-ktx-2.10.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `androidx.work:work-runtime:2.10.0` | 1 | work-runtime-2.10.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `co.touchlab:stately-concurrency-jvm:2.1.0` | 1 | stately-concurrency-jvm-2.1.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `co.touchlab:stately-concurrency:2.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `co.touchlab:stately-concurrent-collections-jvm:2.1.0` | 1 | stately-concurrent-collections-jvm-2.1.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `co.touchlab:stately-concurrent-collections:2.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `co.touchlab:stately-strict-jvm:2.1.0` | 1 | stately-strict-jvm-2.1.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `co.touchlab:stately-strict:2.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `com.github.yarolegovich:DiscreteScrollView:1.5.1` | 1 | DiscreteScrollView-1.5.1.aar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.accompanist:accompanist-drawablepainter:0.36.0` | 1 | accompanist-drawablepainter-0.36.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.auto.value:auto-value-annotations:1.6.3` | 1 | auto-value-annotations-1.6.3.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.code.findbugs:jsr305:3.0.2` | 1 | jsr305-3.0.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.code.gson:gson:2.8.9` | 1 | gson-2.8.9.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.crypto.tink:tink-android:1.8.0` | 1 | tink-android-1.8.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.dagger:dagger:2.59` | 1 | dagger-2.59.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.errorprone:error_prone_annotations:2.28.0` | 1 | error_prone_annotations-2.28.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.guava:failureaccess:1.0.2` | 1 | failureaccess-1.0.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.guava:guava:33.3.1-jre` | 1 | guava-33.3.1-android.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava` | 1 | listenablefuture-9999.0-empty-to-avoid-conflict-with-guava.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.j2objc:j2objc-annotations:3.0.0` | 1 | j2objc-annotations-3.0.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.google.zxing:core:3.5.3` | 1 | core-3.5.3.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.squareup.okhttp3:okhttp-sse:4.12.0` | 1 | okhttp-sse-4.12.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.squareup.okhttp3:okhttp:4.12.0` | 1 | okhttp-4.12.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.squareup.okio:okio-jvm:3.10.2` | 1 | okio-jvm-3.10.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `com.squareup.okio:okio:3.10.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-android:3.1.0` | 1 | coil-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-compose-android:3.1.0` | 1 | coil-compose-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-compose-core-android:3.1.0` | 1 | coil-compose-core-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-compose-core:3.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-compose:3.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-core-android:3.1.0` | 1 | coil-core-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-core:3.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-network-core-android:3.1.0` | 1 | coil-network-core-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-network-core:3.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-network-okhttp-jvm:3.1.0` | 1 | coil-network-okhttp-jvm-3.1.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil-network-okhttp:3.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.coil-kt.coil3:coil:3.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-android:4.1.0` | 1 | koin-android-4.1.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-androidx-compose:4.1.0` | 1 | koin-androidx-compose-4.1.0.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-compose-android:4.1.0` | 1 | koin-compose-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-compose-viewmodel-android:4.1.0` | 1 | koin-compose-viewmodel-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-compose-viewmodel:4.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-compose:4.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-core-jvm:4.1.0` | 1 | koin-core-jvm-4.1.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-core-viewmodel-android:4.1.0` | 1 | koin-core-viewmodel-release.aar | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-core-viewmodel:4.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.insert-koin:koin-core:4.1.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-android-jvm:3.1.2` | 1 | ktor-client-android-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-android:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-content-negotiation-jvm:3.1.2` | 1 | ktor-client-content-negotiation-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-content-negotiation:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-core-jvm:3.1.2` | 1 | ktor-client-core-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-core:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-okhttp-jvm:3.1.2` | 1 | ktor-client-okhttp-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-okhttp:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-websockets-jvm:3.1.2` | 1 | ktor-client-websockets-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-client-websockets:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-events-jvm:3.1.2` | 1 | ktor-events-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-events:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-http-cio-jvm:3.1.2` | 1 | ktor-http-cio-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-http-cio:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-http-jvm:3.1.2` | 1 | ktor-http-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-http:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-io-jvm:3.1.2` | 1 | ktor-io-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-io:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-network-jvm:3.1.2` | 1 | ktor-network-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-network:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-serialization-jvm:3.1.2` | 1 | ktor-serialization-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-serialization-kotlinx-json-jvm:3.1.2` | 1 | ktor-serialization-kotlinx-json-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-serialization-kotlinx-json:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-serialization-kotlinx-jvm:3.1.2` | 1 | ktor-serialization-kotlinx-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-serialization-kotlinx:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-serialization:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-sse-jvm:3.1.2` | 1 | ktor-sse-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-sse:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-utils-jvm:3.1.2` | 1 | ktor-utils-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-utils:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-websocket-serialization-jvm:3.1.2` | 1 | ktor-websocket-serialization-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-websocket-serialization:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-websockets-jvm:3.1.2` | 1 | ktor-websockets-jvm-3.1.2.jar | AUSENTE / UNREVIEWED | Pendiente |
| `io.ktor:ktor-websockets:3.1.2` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `jakarta.inject:jakarta.inject-api:2.0.1` | 1 | jakarta.inject-api-2.0.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `javax.inject:javax.inject:1` | 1 | javax.inject-1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `net.jthink:jaudiotagger:3.0.1` | 1 | jaudiotagger-3.0.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.bouncycastle:bcprov-jdk18on:1.77` | 1 | bcprov-jdk18on-1.77.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.checkerframework:checker-qual:3.43.0` | 1 | checker-qual-3.43.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.androidx.lifecycle:lifecycle-common:2.9.0-beta01` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.4` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime:2.8.4` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0-beta01` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate:2.9.0-beta01` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel:2.9.0-beta01` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.androidx.savedstate:savedstate:1.3.0-beta01` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.animation:animation-core:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.animation:animation:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.annotation-internal:annotation:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.collection-internal:collection:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.foundation:foundation-layout:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.foundation:foundation:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.runtime:runtime-saveable:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.runtime:runtime:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.ui:ui-geometry:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.ui:ui-graphics:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.ui:ui-text:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.ui:ui-unit:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.ui:ui-util:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.compose.ui:ui:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlin:kotlin-bom:1.8.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlin:kotlin-stdlib-common:2.1.20` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.8.21` | 1 | kotlin-stdlib-jdk7-1.8.21.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.8.21` | 1 | kotlin-stdlib-jdk8-1.8.21.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlin:kotlin-stdlib:2.1.20` | 1 | kotlin-stdlib-2.1.20.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:atomicfu-jvm:0.28.0` | 1 | atomicfu-jvm-0.28.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:atomicfu:0.28.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1` | 1 | kotlinx-coroutines-android-1.10.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.10.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.1` | 1 | kotlinx-coroutines-core-jvm-1.10.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-coroutines-slf4j:1.10.1` | 1 | kotlinx-coroutines-slf4j-1.10.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring-jvm:0.6.0` | 1 | kotlinx-io-bytestring-jvm-0.6.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring:0.6.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-io-core-jvm:0.6.0` | 1 | kotlinx-io-core-jvm-0.6.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-io-core:0.6.0` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-serialization-bom:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.8.1` | 1 | kotlinx-serialization-core-jvm-1.8.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-serialization-core:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-serialization-json-io-jvm:1.8.1` | 1 | kotlinx-serialization-json-io-jvm-1.8.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-serialization-json-io:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:1.8.1` | 1 | kotlinx-serialization-json-jvm-1.8.1.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1` | 0 | — (metadata-only) | AUSENTE / UNREVIEWED | Pendiente |
| `org.jetbrains:annotations:23.0.0` | 1 | annotations-23.0.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.jspecify:jspecify:1.0.0` | 1 | jspecify-1.0.0.jar | AUSENTE / UNREVIEWED | Pendiente |
| `org.slf4j:slf4j-api:2.0.16` | 1 | slf4j-api-2.0.16.jar | AUSENTE / UNREVIEWED | Pendiente |

## Obligaciones y límites

- **Licencia ausente:** 278/278 coordenadas carecen de licencia declarada en el grafo resuelto.
- **SPDX válido / ambiguo:** no determinable hasta revisión; el verificador exige expresión SPDX canónica y rechaza `Unknown`/`NOASSERTION`/`LicenseRef-`.
- **Incompatibilidad potencial F-Droid:** no se detectan coincidencias de coordenada con patrones denegados (`com.google.android.gms/play`, `firebase`, `AGPL`, `DIRETTA`, `Sooloos`); la compatibilidad de licencias no puede afirmarse sin licencia declarada.
- **Obligaciones de atribución y redistribución:** a determinar por licencia real de cada artefacto; no se autoaprueba el ledger.
- **Dependencias transitivas:** 1.454 aristas en el grafo resuelto; incluidas en el inventario y en las 278 coordenadas externas.
- **Componentes de revisión especial:** los 102 componentes `metadata-only` requieren aprobación explícita con `metadataOnly=true`; los 176 con artefacto requieren coincidencia exacta de nombre/SHA-256/bytes.
- **Aprobación humana:** pendiente. QA05 no es `VERIFIED` hasta que el propietario apruebe las 278 coordenadas y el export CycloneDX se ejecute con el ledger aprobado y el bundle fijado.
