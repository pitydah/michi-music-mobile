# K30 — Candidato editorial NO APROBADO (no instalar)

Ska es un destino documental pendiente en la semilla reggae. Identidad propuesta `ska`: debe existir exactamente en export MARG real; no sustituir por alias ni crear un registro artificial. `reggae` debe seguir siendo identidad canónica. Base vacía solo para primer despliegue (revisión 0); si existe otra base, reconstruir el corpus real y revisar todas las altas, cambios y retiradas. No se distribuye al APK.

| Afirmación | Referencia | Estado de revisión | Derechos |
|---|---|---|---|
| Panorama: ska antecede a reggae y la evolución incluye rocksteady | UNESCO, decisión 13.COM 10.B.18 (2018), párrafo 1 | Candidata; lectura de fuente, aprobación humana pendiente | Redacción propia propuesta; dictamen y atribución pendientes |
| Relación ska → reggae, no directa ni exclusiva | Misma decisión, párrafo 1 | Candidata; revisar tipo INFLUENCES y alcance | Redacción propia propuesta; dictamen y atribución pendientes |

Referencia consultada 2026-12-10: https://ich.unesco.org/en/decisions/13.COM/10.B.18 . No se reutiliza texto literal, fotografía, audio, logotipo ni video. La referencia trata el reggae, no una historia integral del ska. No se añaden fechas de origen, escenas ni artistas sin fuente adicional. Los approvalId y licenseRef del JSON son referencias de expediente propuestas, NO aprobaciones.

## Secuencia externa (no ejecutada)

1. Obtener export MARG real, fijar pin SPKI real y confirmar el corpus base exacto. Revisar el texto y sus fuentes.
2. Usar `maip_editor.py draft-review --registry REAL.json --expected-registry-sha256 MARG_PIN --base k30_empty_base.json --next k30_ska_next.json --key-id ID --spki-sha256 PIN --output review.json`. Los nombres REAL.json, MARG_PIN, ID y PIN son marcadores de documentación, no valores válidos.
3. Un revisor autorizado completa cada decisión, fecha, fundamento, derechos y atribución, y aprueba el conjunto. No cambiar el binding o inventar dictámenes. Con cambios en datos, regenerar el expediente y revisar de nuevo.
4. `prepare` con los mismos parámetros de entrada (sin `--output`) y `--dossier review.json` muestra el SHA-256 del mensaje exacto MAIP v2. El operador registra y coteja ese hash antes de `sign`, sustituyendo `--expected-registry-sha256` por `--approved-registry-sha256 MARG_PIN`, con `--approved-sha256`, `--private-key`, `--public-key`, `--output`. Conservar expediente y paquete junto al export MARG, no guardar claves privadas en el repositorio ni Drive.
5. Integrador autorizado realiza compatibilidad cruzada Kotlin/Python, prueba de firma, recuperación de paquete v1/v2, instalación SAF y prueba de audio. Sin estas evidencias, NO-GO.
