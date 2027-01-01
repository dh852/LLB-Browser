#!/bin/bash
# Prepares what the Xcode project needs. Usage: pack.sh IosSimulatorArm64|IosArm64 Debug|Release
set -euo pipefail
cd "$(dirname "$0")"
target=$1 kind=$2
gradle=${GRADLE:-gradle}
folder=$(echo "${target:0:1}" | tr 'A-Z' 'a-z')${target:1}
low=$(echo "$kind" | tr 'A-Z' 'a-z')
# With READY=true the shared part has come from an earlier build of the same code.
[ "${READY:-}" = true ] || $gradle --no-daemon "link${kind}Framework$target"
rm -rf build/Shared.xcframework build/assets
xcodebuild -create-xcframework -framework "build/bin/$folder/${low}Framework/Shared.framework" -output build/Shared.xcframework
mkdir -p build/bundles
cp -R ../app/src/main/assets build/assets
cp -R ../app/src/main/res/raw build/assets/raw
rm -rf build/assets/voice
if [ ! -d build/bundles/MLKitTranslate_resource.bundle ]; then
  curl -sSfL -o build/bundles/translate.zip https://github.com/d-date/google-mlkit-swiftpm/releases/download/9.0.3/MLKitTranslate_resource.bundle.zip
  unzip -q -o build/bundles/translate.zip -d build/bundles
fi
xcodegen generate
