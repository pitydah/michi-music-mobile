# Clean-Room Provenance Register — Michi Music Mobile · Signal Truth R3/R4.2

**Scope:** `/home/cristian/michi-music-mobile` (`master`, R4.2 over base `c57d18c0`)
**Policy:** Zero proprietary code, schemas, scripts, protocols, trademarks, icons, strings, or asset files copied from Roon or any other commercial audio player. Every metrology engine, policy, projection, and UI component is derived independently from public technical standards and official Android/Media3 documentation.

| Component / File | Public Standard / Specification Source | Own Algorithm & Implementation Notes | Third-Party Code Copied |
|---|---|---|---|
| `player/.../metrology/SignalTruthTruePeakMeter.kt` | ITU-R BS.1770-5 Annex 2 (inter-sample true peak metering) | Original 32-tap Kaiser-windowed sinc polyphase FIR (`TAP_COUNT = 32`, `KAISER_BETA = 6.0`, `SINC_CUTOFF = 0.94`), unit DC gain normalization per phase, 4× (`≤ 48 kHz`: delays `0.25, 0.50, 0.75`) / 2× (`≤ 96 kHz`: delay `0.50`) / explicit `SAMPLE_PEAK_ONLY` (`> 96 kHz`, returns `null` for `truePeak*`), zero-allocation ring buffer, 400 ms sliding window (10 × 40 ms bins), zero-count `flush()`. | None |
| `player/.../metrology/SignalTruthLoudnessMeter.kt` | ITU-R BS.1770-5 & EBU Tech 3341 (K-weighted M/S/I LUFS) | Original bilinear-transform K-weighting biquad cascade (Stage 1 pre-filter shelf + Stage 2 RLB HPF), 100 ms steps, 400 ms (4 steps) / 3.0 s (30 steps) windows, strict `>` −70.0 LUFS / −10.0 LU gates, exact 36,000-block (1 h) energy buffer + O(1) 0.01 LU histogram fallback (audio-thread `appendBlockEnergy()` strictly O(1), lazy `snapshot()` recompute), `channelLayoutConfirmed` guard prohibiting unconfirmed multichannel weighting. | None |
| `player/.../metrology/SignalTruthFlacMd5Verifier.kt` | RFC 9639 (FLAC STREAMINFO metadata block & MD5 audio signature) | Original incremental MD5 verifier using `java.security.MessageDigest`, strict 34-byte/42-byte header parser, canonical signed little-endian packing (16-bit, 24-bit packed, validated Android 24-in-32 left-aligned with LSB==`0x00` guard, 16-in-32 MSB-aligned with `b0 == 0 && b1 == 0` guard, 32-bit), full producer identity binding (`sessionId`, `queueEntryId`, `periodUidHash`, `decoderGeneration`), live `VERIFYING` progress publishing, `NO_REFERENCE`, `NOT_COMPLETE`, `MISMATCH`, `DECODE_ERROR`, `UNSUPPORTED_FORMAT`. | None |
| `player/.../metrology/SignalTruthRtpJitterEstimator.kt` | RFC 3550 §6.4.1 (RTP interarrival jitter estimator) | Original signed-32-bit wrap-safe estimator `J = J + (|D| - J) / 16`. Intentionally kept disconnected from Mobile UDP sender timestamps (`rtp_receiver_jitter=not_observed_from_mobile`) until an authenticated receiver-arrival telemetry authority exists (`RTP05`/`RTP06`). | None |
| `player/.../Wave2PostDspPcmObserver.kt` & `SignalTruthTracker.kt` | AndroidX Media3 `BaseAudioProcessor` 1.9.0 contract & Michi internal evidence policy | Original read-only PCM tap with exact `Long`/`Double` PCM32 magnitude, prefix-only mixed-carry trimming, throttled `MetrologySnapshot` publication (200 ms + first buffer + EOS), 5 coverage states (`NONE`, `WARMING_UP`, `PARTIAL`, `COMPLETE`, `DISCONTINUOUS`), producer-emitted monotonic `elapsedRealtime` timestamps (no read-time rejuvenation), and strict `flacBaselineGeneration` + identity A→B/repeat-one isolation fence. | None |
| `player/.../wave2/Wave2NativeLosslessExtractor.kt` & `Wave2PrecisionCodecAudioRenderer.java` | Media3 `Metadata.Entry` & RFC 9639 | Original `Wave2NativeFlacStreamInfoEntry` metadata carrier preserving native projected FLAC STREAMINFO across `AUDIO_RAW` projection into `Wave2PrecisionCodecAudioRenderer.extractFlacStreamInfo()` without losing MD5 verification capability. | None |
| `core/.../SignalTruthEvidence.kt` & `SignalTruthRuntimeEvidenceGate.kt` | Michi internal epistemic model (`E1`–`E9`) | Original fail-closed ownership, epoch, TTL (500 ms activity freshness), coverage, `SAMPLE_PEAK_ONLY` precedence before `CERO_MEDIDO`, and symmetric UI/export presentation gate. | None |
| `app/.../SignalTruthMobileSheet.kt`, `SignalTruthFourAxisPanel.kt`, `SignalTruthDisplayFormatting.kt`, `SignalTruthGraphProjector.kt`, `SignalTruthFourAxisProjector.kt` | Michi Aero Design System (`MICHI_SIGNAL_TRUTH_AERO_MAQUETA.html` & `.png`) + Android Compose / WCAG 2.2 | Original Jetpack Compose rendering, semantic node discs, causal 3-layer Aero Neon Flow (128 dp period, 60 dp/s), Aero Hi-Fi metric tiles (`tnum`, NBSP units, LRI/PDI RTL isolation), live FLAC MD5 progress bar, progressive disclosures, TalkBack descriptions, and responsive narrow/`fontScale` stacking. | None |

## Exact Mathematical Specifications & Coefficients (Clean-Room)

### 1. True Peak Polyphase FIR (`SignalTruthTruePeakMeter.kt`)
- Prototype length: `N = 32` taps, window parameter: Kaiser `β = 6.0`, normalized cutoff: `c = 0.94`.
- Fractional delay `d ∈ {0.25, 0.50, 0.75}` (4× for `fs ≤ 48 kHz`) or `d = 0.50` (2× for `48 kHz < fs ≤ 96 kHz`); `fs > 96 kHz` explicitly discloses `SAMPLE_PEAK_ONLY` (`truePeak* = null`).
- For tap index `k ∈ [0, 31]`, `midIdx = 15.0`, `center = 15.5`, `x = k - midIdx - d`, `r = x / center`:
  - `h[k] = c · sinc(c · x) · I₀(β · sqrt(max(0, 1 - r²))) / I₀(β)` (with `sinc(0) = 1.0`).
  - Per-phase unit DC gain normalization: `h_norm[k] = h[k] / Σ h[j]`.
- dB conversion: `20 · log₁₀(|y|)` in IEEE 754 `Double`.
- Reference magnitude check at 48 kHz: `1 kHz: −0.002 dB`, `19.2 kHz: +0.006 dB`, `20 kHz: −0.075 dB`.

### 2. K-Weighting Biquad Cascade & Gating (`SignalTruthLoudnessMeter.kt`)
- **Stage 1 (Pre-filter High-Shelf, bilinear transform at arbitrary `fs ≥ 8 kHz`):**
  - `f₀ = 1681.974450955533 Hz`, `G = 3.999843853973347 dB`, `Q = 0.7071752369554196`
  - `K = tan(π · f₀ / fs)`, `Vh = 10^(G/20)`, `Vb = Vh^0.4996667741545416`, `a₀ = 1 + K/Q + K²`
  - `b₀ = (Vh + Vb·K/Q + K²)/a₀`, `b₁ = 2(K² − Vh)/a₀`, `b₂ = (Vh − Vb·K/Q + K²)/a₀`
  - `a₁ = 2(K² − 1)/a₀`, `a₂ = (1 − K/Q + K²)/a₀`
- **Stage 2 (Revised Low-Frequency B-weighting HPF, bilinear transform):**
  - `f₀ = 38.13547087602444 Hz`, `Q = 0.5003270373238773`
  - `K = tan(π · f₀ / fs)`, `a₀ = 1 + K/Q + K²`
  - `b₀ = 1`, `b₁ = −2`, `b₂ = 1`, `a₁ = 2(K² − 1)/a₀`, `a₂ = (1 − K/Q + K²)/a₀`
- **Channel Weights:** `L/R/C = 1.0`, `LFE = 0.0`, `Ls/Rs/surround = 1.41` (applied only when `channelLayoutConfirmed = true`, always `true` for `channels ≤ 2`).
- **Gating & Loudness Formula:** `L = −0.691 + 10 · log₁₀(mean_weighted_energy)`, strict `>` absolute gate at `−70.0 LUFS` and strict `>` relative gate at `mean_abs − 10.0 LU`.
- **Scaling & Complexity:** 100 ms steps; 4-step (400 ms) Momentary; 30-step (3.0 s) Short-Term. Exact energy array up to 36,000 blocks (1 h); 0.01-LU histogram (8,001 bins spanning `−70.0..+10.0 LUFS`) beyond 1 h; `appendBlockEnergy()` executes in strict O(1) on the audio thread and `computeIntegratedLufs()` evaluates lazily inside `snapshot()`.

### 3. FLAC STREAMINFO MD5 (`SignalTruthFlacMd5Verifier.kt`)
- Computes MD5 over interleaved signed little-endian decoded sample bytes (`16-bit` = 2 B, `24-bit` = 3 B, `32-bit` = 4 B) from frame 0 to EOS without seek/flush.
- Validates strict container padding before stripping: `24-in-32` requires `b0 == 0`; `16-in-32` requires `b0 == 0 && b1 == 0`. Dirty padding fails closed to `UNSUPPORTED_FORMAT`.

### 4. RTP Interarrival Jitter (`SignalTruthRtpJitterEstimator.kt`)
- Signed-32-bit wrap-safe difference `D = (R_j - R_i) - (S_j - S_i)` and smoothing `J ← J + (|D| − J) / 16` (RFC 3550 §6.4.1). Not wired to outbound sender timestamps.

## Verification Boundaries
- Static token scans alone do not certify provenance; this register records the public technical specification and independent design origin for every Signal Truth R3/R4.1/R4.2 component.
- Any future modification citing external papers or specifications must append a row to this register before merge on `master`.
