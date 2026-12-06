# R1.7.3.2 Physical Pairing Test Matrix

Legend: PASS = executed and verified; PASS_HISTORICAL = previously certified
and preserved, not re-executed in this increment; NOT_RUN = not executed;
BLOCKED_DEVICE = the phone is absent from ADB.

## Scanner and lifecycle

| ID | Case | Status | Evidence |
|---|---|---|---|
| PH01-01 | Decoded payload from analyzer thread publishes on main | PASS | `QrScannerDeliveryTest` |
| PH01-02 | Duplicate frames publish once | PASS | `QrScannerDeliveryTest` |
| PH01-03 | Cancel after decode suppresses payload | PASS | `QrScannerDeliveryTest` |
| PH01-04 | Cancelled session rejects later frame | PASS | `QrScannerDeliveryTest` |
| PH01-05 | CameraX crash fixed in source | PASS (unit/static) | no `unbindAll` in scanner; owned unbind |
| PH01-06 | Three physical scans | BLOCKED_DEVICE | phone absent before install |
| PH01-07 | Three physical cancellations/reopens | BLOCKED_DEVICE | phone absent |
| PH02-01 | Bind/release only owned use cases | PASS (static/unit) | `QrCameraBinding` |
| PH02-02 | Late provider callback after close | PASS | released flag + delivery cancel |
| PH02-03 | Bind failure offers manual entry | PASS (code path) | `onCameraError` in dialog |
| PH02-04 | Physical camera release/reopen | BLOCKED_DEVICE | phone absent |

## PIN

| ID | Case | Status | Evidence |
|---|---|---|---|
| PIN-01 | Discovery of the compatible server | PASS_HISTORICAL | prior discovery tests/lab |
| PIN-02 | Identity/strategy resolution | PASS | `ServerPinCapabilityPolicyTest`, `SyncViewModelTest` |
| PIN-03 | Real Android client start | PASS | `R1732PinLabTest` production `LinkClient`, Micro `3511ecbd` |
| PIN-04 | Admin sees session and PIN | PASS | `R1732PinLabTest` HTTPS admin session read |
| PIN-05 | Correct PIN confirms once | PASS | `R1732PinLabTest` |
| PIN-06 | Wrong PIN rejected, session retained | PASS | `R1732PinLabTest`, receiver retry tests |
| PIN-07 | Expiration | NOT_RUN | not executed this increment |
| PIN-08 | Cancellation | NOT_RUN | UI cancel not executed physically |
| PIN-09 | Simultaneous sessions isolated | NOT_RUN | not executed this increment |
| PIN-10 | Rate limiting | PARTIAL | confirm rate limit PASS; start rate limit not executed |
| PIN-11 | Nonce replay | NOT_RUN | server tests only; Mobile replay not executed |
| PIN-12 | PIN not exposed by pair/start | PASS | frozen DTO contract and real response |
| PIN-13 | PIN cannot create Home membership | PASS | Home route precedes PIN; `SyncViewModelTest` |
| PIN-14 | Revocation respected | NOT_RUN | PIN-specific revocation not executed |

## Home

| ID | Case | Status | Evidence |
|---|---|---|---|
| HOME-01 | Admin QR emitted by Micro | PASS_HISTORICAL | T5 `GET /aircat/enrollment-qr` |
| HOME-02 | Classifier processes payload | PASS | Home/QR tests |
| HOME-03 | Real enrollment request | PASS_HISTORICAL | prior T5 lab runs |
| HOME-04 | Request visible administratively | PASS_HISTORICAL | prior T5 lab runs |
| HOME-05 | Approval | PASS_HISTORICAL | prior T5 lab runs |
| HOME-06 | Rejection | PASS_HISTORICAL | enrollment tests |
| HOME-07 | Expired QR | PASS_HISTORICAL | Home tests |
| HOME-08 | Wrong identity | PASS_HISTORICAL | Home identity tests |
| HOME-09 | Wrong SPKI | PASS_HISTORICAL | TLS pin tests |
| HOME-10 | Membership persistence | PASS_HISTORICAL | store suites |
| HOME-11 | Session reuse | PASS_HISTORICAL | Home session tests |
| HOME-12 | Protected operation | PASS_HISTORICAL | prior T5 lab runs |
| HOME-PHYS | Physical QR scan after CameraX fix | BLOCKED_DEVICE | phone absent |

## Delivery

| ID | Case | Status |
|---|---|---|
| PH10 | Four versionCode 943 APKs built and hashed from `b8f51d9a` | PASS |
| PH11 | Physical update install preserving data | BLOCKED_DEVICE |
| PH09 | Full JVM regression + androidTest compile | PASS |
| PH09-CI | Remote 9/9 CI on final HEAD | PASS — run `47586830998` on `b8f51d9a` |
| H20 | Complete physical validation | NOT_PROMOTED |
