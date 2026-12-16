# Branch Consolidation Matrix — Master Development Bunker

Updated 2026-12-16. Canonical branch: `master`.

## Sprint branches / worktrees

| Ref / worktree | SHA | Relation to master | Classification | Retirement |
|---|---:|---|---|---|
| `fix/sci-r1-unified-playback-authority` (local/remote) + `/home/cristian/michi-mobile-sci-r3` | `9e6b41d8` | Ancestor of `master`; only exclusive worktree change (`build/verification/michi-audio/skills-used.tsv`) preserved in `master` | PRESERVED_IN_MASTER | Retire after push/CI and ancestry/content verification |
| `integration/artfix3-atlas-k57-aero03` + `/home/cristian/michi-mobile-artfix3-atlas` | `fdb7fb11` | Tip equals pre-convergence `master` | FAST_FORWARDED_INTO_MASTER | Retire after push/CI |
| `/tmp/opencode/artfix3-atlas/base-artfix3` (detached worktree) | `614ab7ff` + 154 staged ARTFIX3 paths | ARTFIX3 D35 content reconciled and preserved in `master` (`36091bb4`, `fdb7fb11`) | PRESERVED_IN_MASTER | Remove temporary worktree after verifying all 154 paths match/are preserved |
| `feat/mega-wave-integration` / `feat/mega-wave-r28.18-baseline` | `50e046ac` / `fa1497f4` | Ancestors of `master` via merged `394ba4d4`; refs already absent, backup tags retained | ALREADY_INTEGRATED | No action; historical backup tags preserved |
| PR #35 | — | Merged as `394ba4d4` | MERGED | No action |
| PR #37 | — | Head branch `9e6b41d8` fully preserved in `master` | OBSOLETE_AFTER_CONVERGENCE | Close after master push/CI; then delete sprint branch |

## Preserved references and historical branches

Backup tags `backup/mega-wave-integration-50e046ac` and `backup/mega-wave-r28.18-fa1497f4` are preserved. Existing historical branches and detached worktrees (`master-16f2d63b-build`, `master-docs`) are outside the sprint and are not deleted or rewritten. Other open PRs are not part of this sprint and are left untouched unless required by explicit owner direction.

## Deletion policy

Retire a sprint branch/worktree only after demonstrating: (1) every commit is an ancestor of `master` or has no unique patch, (2) no uncommitted/untracked exclusive work remains, and (3) the only unpublished file change was copied and verified in `master`. Never force-push, rewrite history, or run a general branch cleanup.
