#!/usr/bin/env bash
# Bounded UTF-8 reader and catalog index only; Android JSON/Compose tests are separate.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
python3 - "$ROOT/app/src/main/assets/licenses/OPRA-logo-landscape.png.b64" <<'PYLOGO'
import base64, hashlib, pathlib, struct, sys
png = base64.b64decode(''.join(pathlib.Path(sys.argv[1]).read_text().split()), validate=True)
assert png[:8] == b'\x89PNG\r\n\x1a\n'
assert struct.unpack('>II', png[16:24]) == (144, 40)
assert hashlib.sha256(png).hexdigest() == '7acf17f92d816e4cec1fa2dc8071d6e3f6ff559f98a384bb548e9b1d2e816157'
print('OPRA_LOGO_ASSET=PASS (local scaled derivative)')
PYLOGO
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
SRC="$ROOT/player/src/main/java/org/michimusic/player/wave2"
STUB="$ROOT/scripts/mega_wave_r278_peq"
kotlinc "$STUB/Media3CStub.kt" "$STUB/ModeStub.kt" "$SRC/Wave2DspPoliciesAndOracle.kt" \
  "$SRC/OpraCatalogRecords.kt" "$ROOT/scripts/mega-wave-jvm/RunOpraLocalCatalog.kt" -d "$TMP/opra.jar"
kotlin -cp "$TMP/opra.jar" org.michimusic.player.wave2.RunOpraLocalCatalogKt
