#!/usr/bin/env sh
# Runs the pure logic tests on any JVM. Needs kotlinc and an org.json jar:
#   ORG_JSON=/path/to/json.jar ./test.sh
set -e
cd "$(dirname "$0")"
out=$(mktemp -d)
src=app/src/main/java/com/nave/browser
${KOTLINC:-kotlinc} -nowarn -cp "${ORG_JSON:?set ORG_JSON to an org.json jar}" -include-runtime -d "$out/t.jar" \
    $src/utils/UrlUtils.kt $src/privacy/ContentBlocker.kt $src/storage/Store.kt tests/CoreTest.kt
java -cp "$out/t.jar:$ORG_JSON" CoreTestKt
rm -rf "$out"
