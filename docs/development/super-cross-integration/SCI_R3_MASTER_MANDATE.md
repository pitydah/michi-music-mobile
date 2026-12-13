# SCI-R3 master mandate

Persistent execution contract for SCI-R3. This file is the recovery entry point
after compaction, restart or a new supervised run.

## Authority

- Repository: `pitydah/michi-music-mobile`
- Worktree: the active OpenCode worktree for branch `fix/sci-r1-unified-playback-authority`
- Branch: `fix/sci-r1-unified-playback-authority`
- PR: `#37` (open draft, never auto-merge)
- Protected master: `425a22074d4e5c550791470930269f0eca379ae5`

No other branch or PR is created. No force-push, release, branch deletion or
master mutation. SCI-R4 is not an authorization to move pending work elsewhere;
SCI-R3 remains the active sprint until the terminal gate certifies it.

## Loop

```
load SCI_R3_EXECUTION_STATE.json
load SCI_R3_BACKLOG.json
reconcile git state and interrupted task
run tools/sci_r3_terminal_gate.py
COMPLETE -> independent audit -> re-run gate -> final report
CONTINUE -> select next executable task -> implement -> verify -> adversarial review
         -> append evidence -> update backlog/state -> commit -> loop
BLOCKED  -> record exact external blocker, keep backlog, stop
```

IMPLEMENTED is not VERIFIED. A green generic suite is not criterion evidence.
`BLOCKED_EXTERNAL` is not VERIFIED. A later change that touches a product path
invalidates prior evidence for that path. The gate enforces these rules.

## Frozen denominators

- 170 active criteria: 68 TOUCH + 10 VIS + 92 Mega Wave.
- TOUCH-38 and TOUCH-44 deferred; VIS-06 and VIS-08 excluded.
- 120 adversarial scenarios (100 historical reference + 20 reconstructed).
- Historical reconciliation: 403 / 662 paths, 17 / 19 shared, 1048 / 1152
  unions, 75 UI9 + 44 Mega Wave adaptations (deduplicated).
- SCI weights: 5/10/15/10/10/10/10/8/5/7/5/5.

A criterion mapping to an SCI block is frozen in `tools/sci_r3_matrices.py` so
the weighted metric cannot be redefined after seeing results.

## Terminal conditions

`COMPLETE` requires all MW-UI9 P0 defects verified, all 170 criteria verified
with productive consumers and executed evidence, adaptations fully classified,
all 120 scenarios PASS, five-module regressions + lint + builds + AndroidTest
compile green, exact-HEAD CI 9/9, clean worktree, and a second gate run after
the independent audit. Physical H20/D5 certification is reported separately and
is never inferred from emulator or CI results.

## Launch

Interactive session (prepare and test only):

```bash
python3 tools/sci_r3_supervisor.py --dry-run
```

External supervised execution:

```bash
python3 tools/sci_r3_supervisor.py --model deepseek/deepseek-flash
```

The supervisor holds a lock, logs each iteration, detects stagnation, and never
treats the model's prose or OpenCode's exit code as a terminal verdict.
