# SCI-R1 — Super Cross-Integration master plan

Status: **ACTIVE**  
Program: **SUPER CROSS-INTEGRATION — UI9 × MEGA WAVE**  
Branch: `fix/sci-r1-unified-playback-authority`  
Base: `425a22074d4e5c550791470930269f0eca379ae5`  
Last audited master before this sprint: `425a2207` (CI run `48683515135`, 9/9)

## Objective

Reach full functional integration of the currently implemented UI9 and Mega Wave
capabilities, not the deferred Mega Wave roadmap. Structural presence is not
accepted as evidence of productive connection.

## Frozen blocks and weights

| Block | Weight | Scope |
|---|---:|---|
| SCI-01 | 5% | UI9/Mega Wave preservation and inventory |
| SCI-02 | 10% | Semantic reconciliation of shared and adapted files |
| SCI-03 | 15% | Joint local playback authority |
| SCI-04 | 10% | MediaSession and wrapper compatibility |
| SCI-05 | 10% | USB/HAL recovery and cancellation |
| SCI-06 | 10% | Queue, occurrence identity and CUE |
| SCI-07 | 10% | DSP, Precision Sink and evidence |
| SCI-08 | 8% | Now Playing, Aero and Signal Truth |
| SCI-09 | 5% | Persistence, SAF and history |
| SCI-10 | 7% | Michi Control, AirCat, RTP and handoff |
| SCI-11 | 5% | Concurrency and performance |
| SCI-12 | 5% | Regressions and automated certification |

Weights are frozen. A percentage is reported only for criteria whose state is
`VERIFIED`; partial implementation receives no full block credit.

## Execution rule

Every task follows:

`AUDIT → DESIGN → TEST RED → IMPLEMENT → TEST GREEN → ADVERSARIAL REVIEW → REGRESSION → EVIDENCE`

The archived UI9/Mega Wave historical metrics are not rewritten by this sprint.
Deferred Mega Wave formats and hardware features remain in
`SCI_ORIGINAL_MEGA_WAVE_BACKLOG.md`, separate from integration defects.

## P0 findings under action

- **MW-UI9-01** — local UI9 queue commits reached the engine without Mega Wave
  route/USB/manual-stall admission.
- **MW-UI9-02** — the API 31/32 legacy media-key path resolved the session player
  as the gate directly; the session exposes `UI9SessionPlayer`.
- **MW-UI9-03/04/05** — ReceiverLite ownership, post-suspension authority and
  wire-type evidence were re-audited against the MB4-R4 closures.

## Current decision

No `SCI_INTEGRATION_COMPLETE = TRUE` declaration is permitted until every
integration criterion has evidence on the evaluated commit. Physical H20/D5
certification is out of scope without hardware.
