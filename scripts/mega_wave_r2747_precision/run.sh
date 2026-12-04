#!/usr/bin/env bash
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
cat > "$TMP/Usb.kt" <<'KOTLIN'
package android.hardware.usb
object UsbConstants { const val USB_CLASS_AUDIO=1 }
class UsbInterface(val interfaceClass:Int=1,val interfaceSubclass:Int=1,val interfaceProtocol:Int=0)
class UsbDevice { val interfaceCount=0; fun getInterface(i:Int)=UsbInterface() }
KOTLIN
cat > "$TMP/Media.kt" <<'KOTLIN'
package android.media
class AudioAttributes
class AudioFormat
class Spatializer { val isAvailable=false; val isEnabled=false; fun canBeSpatialized(a:AudioAttributes,f:AudioFormat)=false }
class AudioManager { val spatializer=Spatializer() }
KOTLIN
cat > "$TMP/Build.kt" <<'KOTLIN'
package android.os
object Build { object VERSION { const val SDK_INT=36 } }
KOTLIN
kotlinc -J-Xmx384m "$TMP/Usb.kt" "$TMP/Media.kt" "$TMP/Build.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/SignalTruthE2eIntegrityAuditor.kt" \
 "$ROOT/scripts/mega_wave_r2747_precision/RunPrecisionEvidence.kt" -d "$TMP/evidence.jar"
kotlin -cp "$TMP/evidence.jar" RunPrecisionEvidenceKt
