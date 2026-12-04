# Mega Wave R21 — Corpus determinista de PCM, Dither y CUE

**Alcance:** DT-AUD-028 (QA sintética), DT-AUD-015 (insumo de prueba de TPDF), DT-AUD-013 (insumo de frontera gapless), DT-AUD-017 (insumo de CUE). Este documento es **código de QA incorporado** al parche acumulativo, no evidencia de una función Android E2E.

## Ejecución de referencia

Desde la raíz del checkout tras aplicar **solo el parche R21** sobre `master@ac3e5b6e4a17979bb03380e9e7511bf56dc4c315`:

```bash
python3 scripts/verify_wave2_pcm_corpus.py --selftest
python3 scripts/generate_wave2_pcm_corpus.py --output /tmp/qa_corpus_wave2
python3 scripts/verify_wave2_pcm_corpus.py --input /tmp/qa_corpus_wave2
```

El manifest SHA-256 **independiente y versionado** `scripts/wave2_pcm_corpus_golden.sha256.json` se compara con el generado; no se debe regenerar el archivo golden automáticamente en CI. La verificación incluye bytes exactos, RIFF/WAVE, canales, sample rate, integridad de samples y un control negativo que corrompe un byte y exige rechazo.

## Vectores y expectativa técnica

- `01_silence_44k1_s16.wav`: silencio sin ruido ni DC.
- `02_fullscale_48k_s16.wav`: valores extremos signed PCM16, para pruebas de saturación y clipping.
- `03a_..._f32.wav`: float32 sub-LSB (~−108,4 dBFS) original, **NO cuantizado**; `03d_..._f32.wav` cerca de −90 dBFS.
- `03b_..._tpdf_..._s16.wav` y `03c_..._no_tpdf_..._s16.wav`: oráculos de referencia **del generador** para verificar que una cuantización de float32 a PCM16 puede emitir dither; aún falta compararlos con el `Wave2TpdfQuantizer` real. No representan la ruta de salida del DAC.
- `04_gapless_full_...wav` y `04a` + `04b`: la unión de payloads PCM equivale bit por bit al archivo completo; no prueba que Media3 haga gapless real.
- `05_hires_96k_s16.wav`: 96 kHz **PCM16**, no usar como referencia de profundidad 24 bit.
- `06_multichannel_5_1_48k_s16.wav`: seis canales, para verificar bypass y no corrupción de layout.
- `07_multifile_utf8.cue`, `08_multifile_utf16le_bom.cue`: CUE multiarchivo, índice 00/01, y 10 CD frames de pregap intencional en el segundo archivo. No usar este CUE para medir continuidad exacta sin ajustar la semántica de pregap.
- `09..12`: vectores negativos para traversal de ruta, referencia faltante, UTF-8 inválido y RIFF inválido. Su mera presencia **no prueba** que el parser Android los rechace: conectar al parser real antes de cerrar DT-AUD-017.

## Criterios de paso resueltos

1. El corpus es generable con Python 3 estándar, sin red, música protegida ni librerías externas.
2. Repetir generación devuelve exactamente el mismo SHA-256 en todos los archivos bajo el entorno verificado.
3. La verificación rechaza cambios de un byte y manifiestos divergentes del golden versionado.
4. Los archivos gapless directos preservan una continuidad de muestras exacta, y el input de TPDF retiene amplitud float32 por debajo de 1 LSB de PCM16.

## Trabajo que sigue abierto

- DT-AUD-028.CODECS: vectores FLAC, ALAC, AIFF y variantes de encoder delay/padding con licencias y hashes. No marcarlos resueltos con WAV únicamente.
- DT-AUD-015.RUNTIME: comparar la salida real del cuantizador Wave2 contra referencia estadística/espectral y verificar que se active solo cuando haya reducción de precisión.
- DT-AUD-013.RUNTIME: conectar corpus al motor Media3 y certificar frontera gapless/priming en la salida.
- DT-AUD-017.RUNTIME: reproducir CUE multiarchivo/SAF con aplicación real y tests de permisos.

**Regla de evidencia:** pruebas offline validan los oráculos de QA, no el audio físico ni E2E Android.
