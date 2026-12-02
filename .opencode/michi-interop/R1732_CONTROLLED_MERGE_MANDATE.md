# R1.7.3.2 — Controlled Merge & Ecosystem Convergence Mandate

**Date:** 2026-12-02
**Authority:** Operator explicitly authorized merging PR #33 into `master`.
**Repository:** `pitydah/michi-music-mobile` (only Mobile writable).
**External state:** Micro/Link/Player/Stream read-only.

## Baseline verified

| Item | SHA / state |
|---|---|
| Corrective branch | `fix/lote07-pairing-recovery` |
| Corrective HEAD at audit start | `f11e2f03ed0c0bf6aac397a6e084026ce20d92d9` |
| Functional APK build | `7d818a1b0aae09e1fd6b7d3b5a19666df626dded` |
| Code/tests at audit start | `3ae175ee8223730f9c6c6d00513c5d4e6422c586` |
| PR #33 | draft, 42 commits, 94 files, `MERGEABLE` / `CLEAN` |
| Base `master` | `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e` |
| Corrective CI | `46933190426` 9/9 (metadata head) |
| Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` |
| Micro prior freeze | `d8b9aaafa64b78b347ea49a86d1515c9db75d760` (not assumed final) |

## Non-destructive recovery refs

```text
refs/recovery/mobile-master-before-r1732  55ab42bc628d6edd5c71d92caec9fdc6281b0f7e
refs/recovery/mobile-pr33-head            f11e2f03ed0c0bf6aac397a6e084026ce20d92d9
refs/recovery/mobile-functional-7d818a1b  7d818a1b0aae09e1fd6b7d3b5a19666df626dded
refs/recovery/mobile-code-tests-3ae175ee  3ae175ee8223730f9c6c6d00513c5d4e6422c586
refs/recovery/mobile-corrective-tip       f11e2f03ed0c0bf6aac397a6e084026ce20d92d9
```

No reset, clean, force, rewrite, branch deletion, or unrelated-project merge was used.

## Mandatory gates

| # | Gate | Status |
|---:|---|---|
| 1 | History protected and recovery refs created | **PASS** |
| 2 | Full PR diff audited and classified | **PASS** — 94 files; pairing/Home/Sync/AirCat trust/lab CA/docs; no WebUI, Quiet Hi-Fi, or unrelated project code. `UI8PlaylistGeometryParityTest` change is test-only. |
| 3 | Protected features and `d223eb74` equivalents verified | **PASS** — no Metadata/Artist/Intelligence/Atlas/Kitty/Signal/Media3/playlist/album production file is modified by the PR. `d223eb74` was cherry-picked as `e20de417` and is an ancestor of both `master` and the PR; the local `me11v-ux-corrective` branch adds no unique functional commit. |
| 4 | Three residual Home risks reproduced/closed | **PASS** — all three reproduced first: late approval overwrote a newer membership/outcome; a changed serial/role set reused the old lease; sequence writes were split. Fixed with request-fenced atomic commit, serial/role-bound leases and a one-commit sequence write. |
| 5 | Micro integrated candidate adopted or explicitly blocked | **BLOCKED_WAITING_SERVER_FREEZE** — Micro `origin/main` is still `9f198504`; PR #27 head `a9df2bf6` is open/draft on a refactor base; PR #26 is open; no merged integrated main/freeze handoff was published. Prior `d8b9aaaf` remains historical evidence only. |
| 6 | Merge simulated in isolated worktree | **PASS** — `/tmp/opencode/michi-mobile-merge-sim` on `master`; merge was conflict-free, no file deletions, migrations/dependencies/versionCode/manifest/resources inspected. Normal merge commit required (no squash/rebase/force). |
| 7 | Full regression before merge | **PASS** — buildSrc, core 1095, data 1073, player 234, Link 297, AirCat 416, app Normal 3068, app F-Droid 3068, lint, architecture, debug builds, androidTest compile; API 36 instrumented 236 total / 210 executed / 26 skipped / 0 failed. |
| 8 | Publication workflows audited | **PASS** — merge to `master` triggers CI only; no release, APK publication, GitHub release or F-Droid publication workflow is triggered by the merge. |
| 9 | PR ready and merged with normal merge commit | **PASS** — PR #33 MERGED `2026-12-02T21:30:06Z` as `16f2d63b`; 45 commits preserved. |
| 10 | Remote `master` integrated and CI 9/9 | **PASS** — `origin/master` = `16f2d63b`; merge parents verified; tree equals PR head; CI `46975008809` intento 2 **9/9**. |
| 11 | APKs rebuilt from integrated `master` and verified | **PASS** — versionCode 868, CA separation, v2 signature, exact APK launch + TLS frozen-lab/ZimaOS. |
| 12 | Manifests, docs, state, ledger, Desktop updated | **PASS** — this docs commit; Desktop refresh. |
| 13 | 16 integration gates scored separately | **PASS** — 15/16 (93.75%); Micro freeze gate BLOCKED; historical 20/20 remains 16/20 (80%). |

## Residual-risk fixes (new commits)

`322cdced fix(home): fence late approvals and bind leases to membership generation`

`18da49e3 fix(test): wait for appearance dialog dismissal before asserting`

- `HomeMembershipPersistence.saveMembershipIf` is request-fenced; the production store writes membership + sequence and clears the matching pending/outcome in one `SharedPreferences.Editor.commit()`.
- Late approval returns `ENROLLMENT_SUPERSEDED`; a newer membership, outcome, serial or request is preserved.
- `HomeSessionLease` carries `membershipSerial`; reuse requires the same serial and role set. A certificate swap during `/auth/session` is rejected before publishing a token.
- Regression tests added for late approval, stale lease roles/serial, atomic sequence, newer-outcome preservation and failed commit.

## Explicit non-goals

- No release, APK publication, F-Droid/GitHub release publication.
- No physical certification claim; phone `26dfb91d` remains `BLOCKED_HARDWARE`.
- ZimaOS physical remains `NOT_RUN`; `be9785c` is not the freeze.
- No WebUI, Quiet Hi-Fi, or unrelated incomplete project integration.
- No weakening/deletion of tests; skipped tests are not passes.

## Final status

`MASTER_INTEGRATED_CI_PASS — BLOCKED_WAITING_SERVER_FREEZE`

- master/merge `16f2d63b7a48b1b1d8d5d92e51560c3160439f8a`
- PR #33 MERGED; head `18da49e30099e4ebabdf96d9091c63d0fea4f5bf`
- master CI `46975008809` intento 2 **9/9 PASS**
- APK versionCode **868**; exact-APK launch/TLS PASS
- Integration score **15/16 (93.75%)**; historical 20/20 **16/20 (80%) unchanged**
- Physical certification separate: ZimaOS/teléfono `NOT_RUN`; `26dfb91d` `BLOCKED_HARDWARE`
- No release, APK publication, F-Droid/GitHub publication or physical claim.
