#!/usr/bin/env bash
# Builds the extension repository in ./repo from the release APK.
# Version, source id, language and name are read from the build, so they cannot drift.
set -euo pipefail

PKG=eu.kanade.tachiyomi.extension.all.comicevents
OUT=app/build/outputs/apk/release
SRC=app/src/main/java/eu/kanade/tachiyomi/extension/all/comicevents/ComicEventsSource.kt

mkdir -p repo/apk repo/icon

APK_FILE=$(jq -er '.elements[0].outputFile' "$OUT/output-metadata.json")
CODE=$(jq -er '.elements[0].versionCode' "$OUT/output-metadata.json")
VERSION=$(jq -er '.elements[0].versionName' "$OUT/output-metadata.json")
SOURCE_ID=$(sed -nE 's/.*val id: Long = ([0-9]+)L.*/\1/p' "$SRC")
NAME=$(sed -nE 's/.*val name = "([^"]+)".*/\1/p' "$SRC")
LANG_CODE=$(sed -nE 's/.*val lang = "([^"]+)".*/\1/p' "$SRC")
BASE_URL=$(sed -nE 's/.*val baseUrl = "([^"]+)".*/\1/p' "$SRC")
: "${SOURCE_ID:?}" "${NAME:?}" "${LANG_CODE:?}" "${BASE_URL:?}"

APK_NAME="tachiyomi-$LANG_CODE.comicevents-v$VERSION.apk"
cp "$OUT/$APK_FILE" "repo/apk/$APK_NAME"
cp app/src/main/res/mipmap-xxxhdpi/ic_launcher.png "repo/icon/$PKG.png"

jq -nc --arg name "$NAME" --arg pkg "$PKG" --arg apk "$APK_NAME" --arg lang "$LANG_CODE" \
  --argjson code "$CODE" --arg version "$VERSION" --arg id "$SOURCE_ID" --arg url "$BASE_URL" \
  '[{name: $name, pkg: $pkg, apk: $apk, lang: $lang, code: $code, version: $version, nsfw: 0,
     sources: [{name: $name, lang: $lang, id: $id, baseUrl: $url}]}]' > repo/index.min.json
cat repo/index.min.json

if [ -z "${KEYSTORE_FILE:-}" ]; then
  echo "Unsigned build: skipping repo.json"
  exit 0
fi

FINGERPRINT=$(keytool -exportcert -keystore "app/$KEYSTORE_FILE" -alias extension \
  -storepass:env KEYSTORE_PASSWORD | sha256sum | cut -d' ' -f1)
jq -nc --arg name "$NAME" --arg site "https://github.com/$GITHUB_REPOSITORY" --arg fp "$FINGERPRINT" \
  '{meta: {name: $name, shortName: "CE", website: $site, signingKeyFingerprint: $fp}}' > repo/repo.json
cat repo/repo.json
