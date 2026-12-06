#!/bin/sh
# Creates the one signing key for every release of the app and writes keystore.properties.
# RELOADED pins this certificate on first install: lose the key and users must uninstall to update.
# Keep a backup of the .jks file and its password somewhere safe. Never commit them.
set -e
cd "$(dirname "$0")/.."
KEYSTORE="${1:-$HOME/.android-keys/ncupload-release.jks}"
mkdir -p "$(dirname "$KEYSTORE")"
if [ -e "$KEYSTORE" ]; then
    echo "$KEYSTORE already exists; not overwriting it." >&2
    exit 1
fi
printf 'Keystore password (min. 6 chars): '
stty -echo; read -r PASS; stty echo; echo
# RSA 2048 + SHA-256 key; apksigner automatically uses SHA-1 digests in the v1 signature for minSdk < 18.
keytool -genkeypair -keystore "$KEYSTORE" -storepass "$PASS" -keypass "$PASS" \
    -alias ncupload -keyalg RSA -keysize 2048 -validity 36500 \
    -dname "CN=Sony Nextcloud Uploader"
cat > keystore.properties <<PROPS
storeFile=$KEYSTORE
storePassword=$PASS
keyAlias=ncupload
keyPassword=$PASS
PROPS
chmod 600 keystore.properties
echo "Created $KEYSTORE and keystore.properties."
echo "Certificate SHA-256 (for cert_sha256 in pmca-source.yaml later):"
keytool -list -v -keystore "$KEYSTORE" -storepass "$PASS" -alias ncupload | grep 'SHA256:'
