# SCI original criteria traceability

Status: **BLOCKED_EXTERNAL — criterion IDs NOT_AVAILABLE**

## Why no 170-row matrix is published

The SCI-R2 mandate requires a 170-row traceability matrix (78 UI9 deliverables,
92 Mega Wave criteria). The repository does not contain the authoritative ID
lists. The historical Google Docs are not accessible in this environment. Writing
invented IDs, descriptions or percentages would violate the SCI evidence rules.

## Verified aggregate context

| Universe | Verified structural baseline | Historical label source |
|---|---|---|
| UI9 | 403 repaired-UI9 delta paths; 509 post-base paths; 19 shared with Mega Wave post-base | 328 identical / 75 adapted / 78 deliverables (68 TOUCH, 10 VIS) from external historical docs |
| Mega Wave | 662 delta paths; 19 shared; 618 identical / 44 adapted in historical label set | 92 criteria; D2-S 95.9917%, D3-S 91.0583%, D2 92.7250%, D3 89.3917% from external historical docs |
| Union | 1152 paths at `043a5178`; current `871d31aa` delta 1211 paths | Net +59 from SCI-R1/R2 code/docs/tests |

## What is actually verified now

- All 17 original shared paths and the two post-base additions exist in the
  current tree.
- SCI-R2 addressed the integration defects MW-UI9-03..10 with reproducible tests.
- Full player/Data/Link/app Normal/app F-Droid unit suites pass; player/app
  Normal/app F-Droid/metadata lint passes; AndroidTest compiles; KILLCRITIC
  14/14 responsive and 14/14 wiring passes.
- No original criterion percentage is claimed.

## Required to unblock

1. Obtain the authoritative 78 UI9 deliverable table and 92 Mega Wave criterion
   table from the owner or accessible historical docs.
2. Import IDs and descriptions verbatim; do not synthesize.
3. For each ID record: original blob, integrated blob, contract, productive
   consumer, automated test, instrumented/physical evidence, state and limitation.
4. Recompute the frozen weighted matrix only after those rows are populated.

`SCI_INTEGRATION_COMPLETE` remains FALSE while this matrix is missing.
