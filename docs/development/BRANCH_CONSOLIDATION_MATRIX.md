# Branch Consolidation Matrix — Master Development Bunker

Updated 2026-12-16. Canonical branch: `master`.

## Sprint branches / worktrees

| Ref / worktree | SHA | Relation to master | Classification | Retirement |
|---|---:|---|---|---|
| `fix/sci-r1-unified-playback-authority` (local/remote) + `/home/cristian/michi-mobile-sci-r3` | `9e6b41d8` | Ancestor of `master`; only exclusive worktree change (`build/verification/michi-audio/skills-used.tsv`, blob `fa696ccc`) preserved in `master` (`f855f9bd`); PR #37 closed as merged | PRESERVED_IN_MASTER | Retired: remote/local branch deleted and worktree removed after verification |
| `integration/artfix3-atlas-k57-aero03` + `/home/cristian/michi-mobile-artfix3-atlas` | `fdb7fb11` | Tip equals pre-convergence `master`; all 3 committed integration paths preserved | FAST_FORWARDED_INTO_MASTER | Retired: local branch deleted and worktree removed after verification |
| `/tmp/opencode/artfix3-atlas/base-artfix3` (detached worktree) | `614ab7ff` + 154 staged ARTFIX3 paths | All 154 paths present in `master` (147 byte-identical, 7 documented reconciliations); backup patch SHA-256 `9ebba30f...f049b4c` | PRESERVED_IN_MASTER | Removed temporary worktree after verification; backup patch retained in `/tmp/opencode/artfix3-atlas/` |
| `feat/mega-wave-integration` / `feat/mega-wave-r28.18-baseline` | `50e046ac` / `fa1497f4` | Ancestors of `master` via merged `394ba4d4`; refs already absent, backup tags retained | ALREADY_INTEGRATED | No action; historical backup tags preserved |
| PR #35 | — | Merged as `394ba4d4` | MERGED | No action |
| PR #37 | — | Head branch `9e6b41d8` fully preserved in `master`; GitHub reported `MERGED`/closed with merge commit `9e6b41d8` | CLOSED_MERGED_OBSOLETE | Remote/local sprint branch deleted; no release created |

## Preserved references and historical branches

Backup tags `backup/mega-wave-integration-50e046ac` and `backup/mega-wave-r28.18-fa1497f4` are preserved. Existing historical branches and detached worktrees (`master-16f2d63b-build`, `master-docs`) are outside the sprint and are not deleted or rewritten. Other open PRs are not part of this sprint and are left untouched unless required by explicit owner direction.

## Deletion policy

Retire a sprint branch/worktree only after demonstrating: (1) every commit is an ancestor of `master` or has no unique patch, (2) no uncommitted/untracked exclusive work remains, and (3) the only unpublished file change was copied and verified in `master`. Never force-push, rewrite history, or run a general branch cleanup.
