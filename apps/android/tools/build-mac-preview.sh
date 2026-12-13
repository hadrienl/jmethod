#!/bin/bash
# Build de recette reproductible ; le profil ne dépend ni du ticket ni du nom affiché.
set -euo pipefail
[[ $# == 2 && "$1" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Usage: $0 <version> <destination.app>" >&2; exit 2; }
version="$1"
destination="$2"
repo="$(cd "$(dirname "$0")/../../.." && pwd -P)"
profile="$HOME/Library/Application Support/J-Method Essai 30"
cd "$repo/apps/desktop-helpers/macos"
swift build -c release --force-resolved-versions
helper="$(swift build -c release --force-resolved-versions --show-bin-path)/jmethod-ent-login"
mkdir -p "$repo/apps/android/desktopApp/resources/macos"
cp "$helper" "$repo/apps/android/desktopApp/resources/macos/"
cd "$repo/apps/android"
./gradlew --console=plain --max-workers=2 :desktopApp:createDistributable \
  "-Pjmethod.desktopVersion=$version" "-Pjmethod.dataDir=$profile" -Pjmethod.noSecretStore=true
app="desktopApp/build/compose/binaries/main/app/Methodolo J.app"
config="$app/Contents/app/Methodolo J.cfg"
grep -Fxq "java-options=-Djmethod.dataDir=$profile" "$config"
grep -Fxq 'java-options=-Djmethod.noSecretStore=true' "$config"
test -f "$app/Contents/app/resources/jmethod-ent-login"  # Gradle perd le bit x ; l’app en fait une copie exécutable
# Le nom du paquet/exécutable reste ASCII pour jpackage ; le nom présenté à macOS garde l’accent.
/usr/libexec/PlistBuddy -c 'Add :CFBundleDisplayName string Méthodolo J' "$app/Contents/Info.plist" 2>/dev/null || /usr/libexec/PlistBuddy -c 'Set :CFBundleDisplayName Méthodolo J' "$app/Contents/Info.plist"
/usr/libexec/PlistBuddy -c 'Set :CFBundleName Méthodolo J' "$app/Contents/Info.plist"
codesign --force --deep --sign - "$app"
ditto "$app" "$destination"
printf 'Build prête : %s\nProfil : %s\n' "$destination" "$profile"
