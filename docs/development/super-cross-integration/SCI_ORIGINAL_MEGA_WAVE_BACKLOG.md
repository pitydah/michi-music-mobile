# SCI original Mega Wave backlog (out of integration scope)

These are original Mega Wave capabilities not automatically claimed by SCI-R1.
They must not be used to hide an existing integration defect, and existing
implemented capabilities must not be disabled to declare them out of scope.

| ID | Deferred capability | Status |
|---|---|---|
| FMT07 | ALAC native decode | not implemented / deferred |
| FMT08 | FLAC 32-bit | not implemented / deferred |
| FMT10 | AAC/SRC/trim/gapless advanced | partially researched / deferred |
| DIAG04 | HAL diagnostics expansion | not implemented / deferred |
| DIAG05 | Tier 2 expansion | not implemented / deferred |
| DIAG07 | Additional Bluetooth evidence | not implemented / deferred |
| UI08 | Tier 2 controls expansion | not implemented / deferred |
| USB12 | Independent USB playout | not implemented / deferred |
| RTP05 | Receiver confirmations | not implemented / deferred |
| RTP06 | Advanced remote playout | not implemented / deferred |

## SCI-R1 boundary

SCI-R1 fixes incompatibilities in currently implemented capabilities. It does not
add the deferred formats or hardware features above. No absence of these items
blocks an integration GO for the implemented product, but no integration defect
may be reclassified as “deferred scope.”
