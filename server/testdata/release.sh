#!/bin/sh
# Collects the files of a release, their checksums and its text.
# Usage: release.sh VERSION FOLDER NOTES, after "gradlew -PsplitApks assembleRelease"
set -eu
version=$1; out=$2; notes=$3
apksigner=$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)
mkdir "$out"
for abi in arm64-v8a armeabi-v7a x86_64 universal; do
  cp "android/app/build/outputs/apk/release/app-$abi-release.apk" "$out/equusmap-$version-$abi.apk"
  "$apksigner" verify "$out/equusmap-$version-$abi.apk"
done
cp server/docker-compose.yml "$out/"
sed "s/^EQUUSMAP_VERSION=.*/EQUUSMAP_VERSION=$version/" server/example.env > "$out/example.env"
(cd "$out" && sha256sum -- * > SHA256SUMS)
key=$("$apksigner" verify --print-certs "$out/equusmap-$version-universal.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)
test -n "$key"
{
  awk -v v="$version" '/^## /{on=index($0,"["v"]")>0; next} on' CHANGELOG.md
  cat <<TEXT

## Which file

| File | For |
|---|---|
| \`equusmap-$version-arm64-v8a.apk\` | Almost every phone since 2017 |
| \`equusmap-$version-armeabi-v7a.apk\` | Old 32-bit phones |
| \`equusmap-$version-x86_64.apk\` | Emulators, some tablets |
| \`equusmap-$version-universal.apk\` | Any of them, larger |
| \`docker-compose.yml\`, \`example.env\` | The server: [guide](https://github.com/equusMonoPectoralis/equusmap/blob/v$version/docs/server.md) |

Server image: \`equusmonopectoralis/equusmap-server:$version\`

Check the files: \`sha256sum --ignore-missing -c SHA256SUMS\`. The APK files are signed with the certificate \`$key\` (SHA-256).
TEXT
} > "$notes"
