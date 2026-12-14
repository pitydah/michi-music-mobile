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

## Non-interactive execution contract (2026-12-13)

`opencode run` cannot answer an `ask` rule: a permission request in a
non-interactive child is auto-rejected and the turn ends asking the operator.
Two mechanisms exist and neither is implicit:

1. `.opencode/opencode.jsonc` in this worktree grants a narrow allow-list:
   sprint scripts, unittest/pytest, `./gradlew`, git read/add/commit/apply,
   `gh run view|list`, `ls`, `rg`. Everything else keeps the global policy.
2. `--approve-noninteractive` adds `--auto` to the child. It approves every rule
   that is not explicitly denied, so it is requested per invocation and recorded
   in `.sci-r3/state.json` (`mode`) and in `iteration-NNNN.meta.json`.

Canonical command once the owner authorizes a real sprint:

```bash
python3 tools/sci_r3_supervisor.py \
  --opencode-bin /home/cristian/.opencode/bin/opencode \
  --model deepseek/deepseek-flash \
  --agent build \
  --approve-noninteractive \
  --max-iterations 0
```

`JAVA_HOME` and `ANDROID_HOME` are injected only into the child when the
directories exist (`--java-home`, `--android-home`); the default JDK 21 is the
Gradle-provisioned `/home/cristian/.gradle/jdks/jetbrains_s_r_o_-21-amd64-linux.2`.

Exit codes: `0` COMPLETE, `10` budget/stagnation pause, `11` PAUSED_PERMISSION,
`20` blocked or external pause, `30` integrity error, `3` lock held,
`130` interrupted.

`--max-iterations` now counts iterations started by the current invocation; the
historical `iteration` counter is preserved separately.

## Terminal obligations (LOOP-10 / LOOP-11)

- **LOOP-10 — CI flow.** A ready local candidate without CI evidence must not
  wait: publishing is an owner decision, so the supervisor pauses with
  `PAUSED_EXTERNAL`. A queued run is polled a bounded number of times, the time
  budget is checked before each wait, and a failed or mismatched run returns to
  development instead of looping.
- **LOOP-11 — scheduler.** Terminal tasks (`INF-05` matrix denominator, `INF-06`
  adaptation reconciliation, `INF-07` independent audit) are selected by their
  own unmet contract, never by the accidental emptiness of a filtered list. The
  global pending set and the avoid-filtered eligible set are distinct, so an
  avoided task is never mistaken for a closed one.

`FB-01..FB-05` are referenced by the improvement plan but their text is not
present in this worktree; they are recorded as UNKNOWN and must not be invented.
When the text is available they enter the backlog as ordinary defects, outside
the frozen 170/120 denominators.

## Operating profile for the next SCI-R3 run (2026-12-13, verified)

- Executor: `--agent build` (the orchestrator delegates; the productive agent writes).
- Model: `deepseek/deepseek-flash`, no fallback, no provider switch.
- Toolchain: `JAVA_HOME=/home/cristian/.gradle/jdks/jetbrains_s_r_o_-21-amd64-linux.2`,
  `ANDROID_HOME=/home/cristian/Android/Sdk` (injected into the child by the supervisor).
- Approvals: `--approve-noninteractive` is required for an unattended writing run;
  without it the child can only inspect, build and test.
- Memory: OpenCode-Mem with explicit capture. The repository checkpoint is the
  resume point; Engram is retired and must not be used.
- Publication: off unless `--allow-publish --expect-repo pitydah/michi-music-mobile`
  is passed; it only ever pushes the current non-protected branch to its upstream,
  never `master`, never force. The `--expect-repo` guard verifies the remote URL.
- Batch selection: the scheduler picks by contract, not by list emptiness.
  Deferred criteria (TOUCH-38/44, VIS-06/08) are outside the 170 and must not
  create an impossible closure loop.
- No percentage quotas and no step-limit changes without measured evidence.
- Delegation: implementation goes to a productive agent; reviewers and judges stay
  read-only and are used only for concurrency, security, data-loss risk,
  architectural change, hard regressions or terminal milestones. No review chains
  for small changes: inspect → implement → test → report.
- FB-01..FB-05 are recorded as P1 defects (verification obligations). They do not
  alter the 170-criterion or 120-scenario denominators.

Canonical command:

```bash
cd /home/cristian/michi-mobile-sci-r3
python3 tools/sci_r3_supervisor.py \
  --opencode-bin /home/cristian/.opencode/bin/opencode \
  --model deepseek/deepseek-flash \
  --agent build \
  --approve-noninteractive \
  --max-hours 6 \
  --max-iterations 0
```

Add `--allow-publish --expect-repo pitydah/michi-music-mobile` only when the owner
authorizes publication for that run.

## State authority

`Git` and the productive files are the source of truth. `.sci-r3/state.json` is
the live operational counter; `SCI_R3_EXECUTION_STATE.json` is the durable
snapshot; `SCI_R3_CHECKPOINT.md` is a derived projection. `gate_head` records the
tree the gate evaluated; any later documentation commit descends from it and
must be documentation-only. Never reconstruct a plan from the checkpoint and
never reset counters to make a limit disappear.

## 2026-12-13 resurrection mandate

The active goal is productive SCI-R3 closure, not more OpenCode infrastructure.
The supervisor is the continuity mechanism: `build` agent, DeepSeek Flash,
6-hour authorized budget, publication allowed only to the existing branch and
PR #37. FB-01..FB-05, UI9 pending, Mega Wave pending, the five adversarial
scenarios, INF-05/06/07 and semantic historical reconciliation are executable.
Physical certification and RELEASE_GO remain separate.

## 2026-12-14 final convergence mandate

Continue from certified code candidate `7c92cb53` and documentary HEAD
`31b4c6f7`, preserving all later legitimate work. The historical supervisor
stopped with `PAUSED_BUDGET`; no new infrastructure, no SCI-R4, no master
edits, no merge/release/force-push, and no changes outside
`/home/cristian/michi-mobile-sci-r3` and branch
`fix/sci-r1-unified-playback-authority` (PR #37).

Close the remaining realizable software work without inventing evidence or
protocol:

- QA05: validate the CycloneDX 1.5 schema/BOM generator against the pinned
  official bundle, fix real verifier defects, and prepare the unreviewed
  license table for owner approval; QA05 remains human-review pending.
- TOUCH-64: verify the software ergonomic preparation (>=48dp targets, compact
  widths, text scales, lower transport/dock/MiniPlayer/close actions); physical
  thumb-reach acceptance remains pending and is not invented.
- RTP05/RTP06: verify fail-closed policy and software session paths; do not
  invent receiver ACKs or confirmed playout; keep external contract and
  two-device physical obligations explicit.
- Ratify recent Resurrection accreditations and run one independent read-only
  terminal KILLCRITIC audit (INF-07) after stabilization; fix only confirmed
  software defects and revalidate affected scope.
- Keep the 170/120/119 denominators and gate conditions unchanged. Do not
  declare `SCI_R3_COMPLETE`, `SCI_SOFTWARE_INTEGRATION_COMPLETE`,
  physical certification, or `RELEASE_GO` unless the gate's actual conditions
  are met. Publish only to the authorized branch/PR and verify CI 9/9 for the
  real code candidate (docs-only descendants are allowed by the gate).
