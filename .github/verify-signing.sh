#!/usr/bin/env bash
# usage: verify-signing.sh app.apk   (env: KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS)
set -euo pipefail
EXPECTED="9C:A6:18:66:57:B9:3B:01:DC:2D:63:2E:B7:34:2D:9C:8B:5C:5E:11:A5:70:28:69:50:04:CC:6F:8E:AE:1C:D6"
APKSIGNER="${APKSIGNER:-$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)}"
clean() { tr -d ': \r' | tr 'A-F' 'a-f'; }

key=$(keytool -J-Duser.language=en -list -v -keystore "$KEYSTORE_FILE" -alias "$KEY_ALIAS" \
  -storepass:env KEYSTORE_PASSWORD | sed -n 's/^[[:space:]]*SHA256: //p' | head -1 | clean)
report=$("$APKSIGNER" verify --print-certs "$1")
apk=$(printf '%s\n' "$report" | grep -v 'Source Stamp' | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u | clean)

echo "Keystore SHA-256: $key"
echo "APK SHA-256:      $apk"
[ -n "$key" ] && [ "$apk" = "$key" ] || { echo "::error::APK and keystore certificates differ"; exit 1; }
[ "$key" = "$(echo "$EXPECTED" | clean)" ] || { echo "::error::Keystore is not the expected raj.jks"; exit 1; }
echo "Signing verified"
