# SCI-R3 TOUCH-64 — software ergonomic preparation verification

## Contract and boundary

`SCI_R3_UI9_46_ACCEPTANCE_EXTRACT.md` records the original UI9-21 scope:
lower dock, MiniPlayer, transport controls and the lower Now Playing close
action are prepared for ergonomic reach. The same plan explicitly excludes
physical thumb-reach certification and defines no universal numeric one-hand
band. Therefore this document verifies the software preparation only.
TOUCH-64 remains **HUMAN_REVIEW_PENDING / BLOCKED_EXTERNAL**, not `VERIFIED`,
until the owner accepts the ergonomic scope or supplies a measurable band.

## Verified software properties

- **Transport targets:** `MichiPlaybackControls` computes slot geometry with
  `ui9TransportLayout` and clamps side/play hit sizes to
  `MichiSpacing.minTouchTarget` (48dp) at narrow widths and text scales;
  secondary actions move to a second row instead of collapsing opening targets.
  Source: `app/src/main/java/org/michimusic/mobile/ui/components/UI9AdaptiveTouchLayout.kt`
  lines 22, 39; `.../premium/MichiPlaybackControls.kt` lines 245, 262-263,
  300-303; `.../theme/MichiTokens.kt` line 30.
- **MiniPlayer:** measured width is used (`BoxWithConstraints`), not a stale
  configuration; `UI9MiniPlayerSlots` preserves independent open/play/next
  targets, stacking vertically at very narrow widths; actions keep 48dp
  minimum and single-tap dispatch. Source: `.../components/MiniPlayer.kt` lines
  109, 156, 177; `.../components/UI9MiniPlayerSlots.kt`.
- **Lower dock:** `BottomNavBar` applies `navigationBarsPadding()`, uses
  measured window geometry with 48dp row heights/targets, scroll fallback on
  narrow/short windows, and a two-row high-text-scale layout. Source:
  `.../components/BottomNavBar.kt` lines 116, 126, 146;
  `.../components/UI9DockGeometry.kt`.
- **Now Playing lower close and utility actions:** the close action is
  available both at the top and in the bottom `UI9ReachActions` band
  (`now_playing_reach_close`, line 591) alongside queue/equalizer/more actions;
  `NowPlayingScreen` applies `navigationBarsPadding()` (line 295) and scrolls
  to keep footer/actions reachable in compact windows; `UI9ReachActions` wraps
  at narrow widths without overlapping 48dp targets. Source:
  `app/src/main/java/org/michimusic/mobile/ui/screens/NowPlayingScreen.kt`
  lines 295, 491, 521, 591; `.../components/UI9ReachActions.kt`.
- **System gestures and Aero preservation:** native touch policy forwards
  single-finger scroll/system cancel while suppressing orphaned-up and
  multi-touch leaks (`UI9NativeTouchPolicyTest`, `UI9GestureLifetimeTest`);
  transport symmetry and Aero visual contract are unchanged
  (`AeroTransportSymmetryTest`). No Aero redesign was introduced.

## Executed validation (current tree)

Bounded `gradle-run` targeted command, exit 0, `failed_tasks=[]`:

```
./gradlew :app:testNormalDebugUnitTest \
  --tests org.michimusic.mobile.ui.components.UI9AdaptiveTouchLayoutTest \
  --tests org.michimusic.mobile.ui.components.UI9AdaptiveTouchComposeTest \
  --tests org.michimusic.mobile.ui.components.UI9MiniPlayerSlotsComposeTest \
  --tests org.michimusic.mobile.ui.components.UI9ReachActionsComposeTest \
  --tests org.michimusic.mobile.ui.components.UI9RemoteTransportLayoutTest \
  --tests org.michimusic.mobile.ui.components.UI9DockGeometryTest \
  --tests org.michimusic.mobile.ui.components.UI9NativeTouchPolicyTest \
  --tests org.michimusic.mobile.ui.components.UI9GestureLifetimeTest \
  --tests org.michimusic.mobile.ui.components.MiniPlayerContentTest \
  --tests org.michimusic.mobile.ui.components.M60_2DockNavigationTest \
  --tests org.michimusic.mobile.ui.components.UI9NowPlayingArtworkSlotComposeTest \
  --tests org.michimusic.mobile.ui.components.premium.AeroTransportSymmetryTest \
  --tests org.michimusic.mobile.navigation.BottomNavRoutingTest
```

Coverage includes 320dp and narrower widths, 1.0/1.3/1.5/2.0 font scales,
48dp target assertions, disjoint bounds, measured-window precedence, dock
scroll/two-row fallback, single-tap action dispatch and transport symmetry.

## Remaining external/acceptance obligation

- Owner/ergonomics acceptance of the one-hand scope (or explicit acceptance of
  the limited software-preparation scope) remains pending.
- No physical thumb-reach metric or universal anatomical band is claimed.
