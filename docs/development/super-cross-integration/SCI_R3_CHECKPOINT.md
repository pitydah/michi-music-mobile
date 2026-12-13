# SCI-R3 checkpoint

- Updated: 2026-12-12
- Branch: `fix/sci-r1-unified-playback-authority`
- Gate: **CONTINUE** (10)
- Active task: `MW-UI9-16` (VERIFYING), followed by 17/18/20 VERIFYING and 19 VERIFYING
- Criteria open: 170/170
- Open P0: 27
- Scenarios: 11/120 PASS, 109 pending
- Adaptations classified: 0/119
- HEAD: `453569a9`; exact-HEAD CI 9/9 PASS (run `49047931490`)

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

Exact-HEAD CI `49047931490` passed 9/9 at `453569a9`: Lint, Unit Normal,
Unit F-Droid, Room, Build Normal, Build F-Droid, Instrumented API 36, UI7
Release Gate and Quality Gate. Local `:player:testDebugUnitTest`, PSM handoff
tests, multi-flavor lint and both AndroidTest compilations also passed. The
five-module local command was interrupted for time; CI covers Jobs B and C.

## Next exact action

1. Start the external supervisor from `/home/cristian/michi-mobile-sci-r3`.
2. Verify MW-UI9-11…20 at the new HEAD, then audit the 170 criteria and 120
   scenarios with per-row evidence.
3. Run the independent KILLCRITIC audit only when the gate reports no remaining
   software task; the gate remains the only authority for completion.
