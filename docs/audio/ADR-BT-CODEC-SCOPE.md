# ADR-BT — Observación pública Bluetooth y límites de códec

Fecha: 2026-12-19 (OC-10). Estado: **POLÍTICA VIGENTE / CODEC ACTIVO NO ACREDITADO**.

## Contexto

- `Wave2PublicBluetoothProfileQuery.Snapshot` expone únicamente `connectionState`, `a2dpStreaming` y `observedAtMs`; no entrega códec negociado, bitrate ni profundidad.
- `Wave2WirelessDiagnosticsCoordinator` y `Wave2SignalTruthBackendSection` consumen eventos públicos de perfil (A2DP/LE Audio) con permiso `BLUETOOTH_CONNECT`, correlación por peer y frescura monotónica; las APIs privilegiadas/ocultas no se usan.
- `docs/AUDIO_ROUTE_LDAC.md` ya corrigió la documentación para no inferir LDAC/aptX/LC3, bitrate, hi-res ni DAC remoto a partir del archivo o de la tasa solicitada.
- La investigación histórica (`INV-08`, `DIAG07`) no encontró una fuente pública legítima que garantice códec activo en API31–36 para una app ordinaria.

## Decisión

1. Toda observación Bluetooth pública se publica como conexión/actividad/TTL del peer; el códec activo se representa como `UNKNOWN` salvo evidencia pública correlacionada y semánticamente válida.
2. Prohibido usar `@SystemApi`, reflexión, hidden API, permisos privilegiados, root o supuestos OEM para "cerrar" DIAG07.
3. El diagnóstico de ruta/peer debe invalidarse ante cambio de peer, ruta, permiso revocado, callback tardío o timeout; sin `SecurityException` ni crash.
4. Si el propietario desea limitar el criterio literal de DIAG07 a observación pública honesta, debe aprobar una ADR de alcance expresa; este documento no autoaprueba ese cambio.

## Consecuencias

- `DIAG07` literal (códec activo) permanece `BLOCKED_EXTERNAL` por limitación de plataforma; `DIAG07_PUBLIC_OBSERVATION_GO` puede acreditarse con snapshot público y pruebas negativas.
- No se muestran etiquetas de códec ni claims bit-perfect en UI a partir de datos no observados.
