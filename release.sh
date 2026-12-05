#!/usr/bin/env bash
set -euo pipefail

# Extract version from build.gradle.kts
VERSION_NAME=$(grep 'versionName' app/build.gradle.kts | head -1 | sed 's/.*"\(.*\)".*/\1/')
TAG="v${VERSION_NAME}"

# The in-app updater installs over the current app, which Android only allows
# when versionCode goes up. Compare with the latest release tag.
VERSION_CODE=$(grep 'versionCode' app/build.gradle.kts | head -1 | sed 's/[^0-9]//g')
PREV_TAG=$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null || true)
if [ -n "$PREV_TAG" ]; then
    PREV_CODE=$(git show "${PREV_TAG}:app/build.gradle.kts" | grep 'versionCode' | head -1 | sed 's/[^0-9]//g')
    if [ "$VERSION_CODE" -le "$PREV_CODE" ]; then
        echo "ERROR: versionCode ${VERSION_CODE} must be greater than ${PREV_CODE} (${PREV_TAG})"
        exit 1
    fi
fi

echo "Building release APK for ${TAG}..."
./gradlew :app:assembleRelease

APK_PATH="app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$APK_PATH" ]; then
    echo "ERROR: APK not found at $APK_PATH"
    exit 1
fi

echo "Creating git tag ${TAG}..."
git tag -a "$TAG" -m "Release ${TAG}"
git push origin "$TAG"

echo "Creating GitHub release..."
gh release create "$TAG" "$APK_PATH" \
    --title "$TAG" \
    --notes "Release ${TAG}" \
    --latest

echo "Done! Release ${TAG} published."
