# SCI-R3 checkpoint

- Updated: 2026-12-12
- Branch: `fix/sci-r1-unified-playback-authority`
- Gate: **CONTINUE** (10)
- Active task: `MW-UI9-16` (VERIFYING), followed by 17/18/20 VERIFYING and 19 VERIFYING
- Criteria open: 170/170
- Open P0: 27
- Scenarios: 11/120 PASS, 109 pending
- Adaptations classified: 0/119
- HEAD: `399c64e6`

## Last result

G1 production changes are implemented with targeted executed tests:

- typed install execution with a real `playIssued` flag and installed-but-denied queues;
- typed prepared-handoff resume consumed by `PlaybackSessionManager`, including a
  distinct pending sensitive recovery result;
- `SensitiveRecoveryTransactions` with bounded terminal history;
- ambiguous `Handled` removed for exclusive lab transitions and uncorrelated resumes;
- proportional external remove/move/setPlayWhenReady/clear invalidation;
- `HANDOFF_PREPARATION` cannot consume a human lease and is authorized only while
  a transfer intent is pending.

The five-module local suite is running; no exact-HEAD CI claim exists yet.

## Next exact action

1. Run the PSM handoff tests after the typed-result change.
2. Complete the five-module suite, lint and AndroidTest compile.
3. Push the authorized branch and verify exact-HEAD CI 9/9.
4. Hand off to `tools/sci_r3_supervisor.py` for the 170-criterion and 120-scenario
   audit. The gate remains the only authority for completion.
