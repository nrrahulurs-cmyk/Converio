#!/usr/bin/env bash
# Reproducible macOS (arm64) packager and OS integrator for Converio (Java 21 LTS + .NET 10 hybrid).
# Packages:
#   - Self-contained .NET 10 osx-arm64 Converio (Desktop) + converio-cli
#   - Shaded Java 21 converio-engine.jar + converio-planner.jar
#   - Trimmed, compatible Java 21 LTS runtime via jlink (engines/java/runtime)
#   - Bundled native engines (rhwp, 7zip), macOS .icns icon, localized Finder Services, LaunchAgent, CLI symlinks.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP_BUNDLE="${CONVERIO_APP_BUNDLE:-/Applications/Converio.app}"
VERSION="${CONVERIO_VERSION:-2.7.0}"
RID="${CONVERIO_RID:-osx-arm64}"

if [ -z "${JAVA_HOME:-}" ]; then
  if JAVA_HOME_21="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
    export JAVA_HOME="$JAVA_HOME_21"
  elif [ -d "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" ]; then
    export JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
  elif [ -d "/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home" ]; then
    export JAVA_HOME="/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home"
  fi
fi
if [ -z "${DOTNET_ROOT:-}" ] && [ -d "/opt/homebrew/opt/dotnet@10/libexec" ]; then
  export DOTNET_ROOT="/opt/homebrew/opt/dotnet@10/libexec"
fi
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}/opt/homebrew/opt/dotnet@10/bin:/usr/local/share/dotnet:/opt/homebrew/bin:$PATH"

STAGE="$(mktemp -d /tmp/converio-pkg.XXXXXX)"
cleanup() { rm -rf "$STAGE"; }
trap cleanup EXIT

echo "=== 1. Build & Test Java 21 Maven Reactor ==="
mvn -f "$REPO_ROOT/java/pom.xml" -q test package

echo "=== 2. Build Custom Trimmed Java 21 LTS Runtime via jlink ==="
JLINK_RUNTIME="$STAGE/java-runtime"
"$JAVA_HOME/bin/jlink" \
  --add-modules java.base,java.desktop,java.sql,java.xml,java.logging \
  --strip-debug \
  --no-header-files \
  --no-man-pages \
  --compress=zip-6 \
  --output "$JLINK_RUNTIME"
"$JLINK_RUNTIME/bin/java" -version
du -sh "$JLINK_RUNTIME"

echo "=== 3. Publish Self-Contained .NET 10 ($RID) Desktop App + CLI ==="
BUNDLE_TMP="$STAGE/Converio.app"
MACOS_DIR="$BUNDLE_TMP/Contents/MacOS"
RES_DIR="$BUNDLE_TMP/Contents/Resources"
mkdir -p "$MACOS_DIR/engines/java" "$RES_DIR"

dotnet publish "$REPO_ROOT/src/Converio.App/Converio.App.csproj" -c Release -r "$RID" --self-contained true \
  -p:PublishSingleFile=false -p:DebugType=none -p:DebugSymbols=false -o "$MACOS_DIR" --nologo -v minimal
dotnet publish "$REPO_ROOT/src/Converio.Cli/Converio.Cli.csproj" -c Release -r "$RID" --self-contained true \
  -p:PublishSingleFile=false -p:DebugType=none -p:DebugSymbols=false -o "$MACOS_DIR" --nologo -v minimal

echo "=== 4. Package Java 21 JARs, Trimmed Runtime, and Bundled Native Engines ==="
cp "$REPO_ROOT/java/converio-engine/target/converio-engine.jar" "$MACOS_DIR/engines/java/"
cp "$REPO_ROOT/java/converio-planner/target/converio-planner.jar" "$MACOS_DIR/engines/java/"
cp -R "$JLINK_RUNTIME" "$RES_DIR/java-runtime"
if [ -d "$REPO_ROOT/engines/rhwp" ]; then cp -R "$REPO_ROOT/engines/rhwp" "$MACOS_DIR/engines/"; fi
if [ -d "$REPO_ROOT/engines/7zip" ]; then cp -R "$REPO_ROOT/engines/7zip" "$MACOS_DIR/engines/"; fi

echo "=== 5. Generate macOS Icon, Localized Finder Resources & Info.plist ==="
ICONSET="$STAGE/converio.iconset"
mkdir -p "$ICONSET"
SRC_PNG="$REPO_ROOT/src/Converio.App/Assets/Icons/filee.png"
for sz in 16 32 128 256 512; do
  sips -z "$sz" "$sz" "$SRC_PNG" --out "$ICONSET/icon_${sz}x${sz}.png" >/dev/null
  sz2=$((sz * 2))
  sips -z "$sz2" "$sz2" "$SRC_PNG" --out "$ICONSET/icon_${sz}x${sz}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$RES_DIR/converio.icns"
cp -R "$REPO_ROOT/installer/macos/"*.lproj "$RES_DIR/"

sed -e "s/__VERSION__/$VERSION/g" -e "s/__BUNDLE_VERSION__/$VERSION/g" \
  "$REPO_ROOT/installer/macos/Info.plist" > "$BUNDLE_TMP/Contents/Info.plist"
/usr/libexec/PlistBuddy -c "Add :LSEnvironment dict" "$BUNDLE_TMP/Contents/Info.plist"
/usr/libexec/PlistBuddy -c "Add :LSEnvironment:PATH string /opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin" "$BUNDLE_TMP/Contents/Info.plist"
/usr/libexec/PlistBuddy -c "Add :LSEnvironment:CONVERIO_JAVA_PLANNER string 1" "$BUNDLE_TMP/Contents/Info.plist"

echo "=== 6. Install $APP_BUNDLE, Sign, and Register macOS Integrations ==="
pkill -f "Converio\.app/Contents/MacOS/(Converio|Filee)" 2>/dev/null || true
rm -rf "$HOME/Applications/Converio.app" 2>/dev/null || true
sleep 0.5
mkdir -p "$(dirname "$APP_BUNDLE")" "$HOME/.local/bin" "$HOME/Library/LaunchAgents"
rm -rf "$APP_BUNDLE"
/usr/bin/ditto "$BUNDLE_TMP" "$APP_BUNDLE"
chmod -R u+w "$APP_BUNDLE/Contents/Resources/java-runtime"
/usr/bin/xattr -dr com.apple.quarantine "$APP_BUNDLE" 2>/dev/null || true
SIGN_IDENTITY="${CONVERIO_CODESIGN_IDENTITY:-}"
if [ -z "$SIGN_IDENTITY" ]; then
  SIGN_IDENTITY="$(security find-identity -v -p codesigning 2>/dev/null | awk -F'"' '/Developer ID Application:|Apple Development:/ {print $2; exit}')"
fi
SIGN_IDENTITY="${SIGN_IDENTITY:--}"
echo "Code-signing identity: $SIGN_IDENTITY"

find "$APP_BUNDLE/Contents/Resources/java-runtime" -type f \( -name "*.dylib" -o -perm -111 \) -print0 | \
  while IFS= read -r -d '' bin; do
    if file "$bin" | grep -q "Mach-O"; then
      /usr/bin/codesign --force --sign "$SIGN_IDENTITY" "$bin" 2>/dev/null || true
    fi
  done
/usr/bin/codesign --force --deep --sign "$SIGN_IDENTITY" --entitlements "$REPO_ROOT/installer/macos/entitlements.plist" "$APP_BUNDLE"
/usr/bin/codesign --verify --deep --strict "$APP_BUNDLE"

LSREGISTER="/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"
"$LSREGISTER" -f "$APP_BUNDLE"
defaults write pbs NSServicesStatus -dict-add \
  '"com.converio.app - Convert with Converio - convertFiles"' \
  '{ "enabled_context_menu" = 1; "enabled_services_menu" = 1; "presentation_modes" = { "ContextMenu" = 1; "ServicesMenu" = 1; }; }'
/System/Library/CoreServices/pbs -update

cat > "$HOME/.local/bin/converio" <<EOF
#!/bin/sh
export PATH="/opt/homebrew/bin:\$PATH"
export CONVERIO_JAVA_PLANNER="\${CONVERIO_JAVA_PLANNER:-1}"
exec "$APP_BUNDLE/Contents/MacOS/converio-cli" "\$@"
EOF
chmod +x "$HOME/.local/bin/converio"
ln -sf "$HOME/.local/bin/converio" "$HOME/.local/bin/filee"

cat > "$HOME/Library/LaunchAgents/com.converio.app.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key>
  <string>com.converio.app</string>
  <key>AssociatedBundleIdentifiers</key>
  <array>
    <string>com.converio.app</string>
  </array>
  <key>ProgramArguments</key>
  <array>
    <string>$APP_BUNDLE/Contents/MacOS/Converio</string>
    <string>--background</string>
  </array>
  <key>EnvironmentVariables</key>
  <dict>
    <key>PATH</key>
    <string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string>
    <key>CONVERIO_JAVA_PLANNER</key>
    <string>1</string>
  </dict>
  <key>LimitLoadToSessionType</key>
  <string>Aqua</string>
  <key>RunAtLoad</key>
  <true/>
  <key>KeepAlive</key>
  <false/>
</dict>
</plist>
EOF

echo "=== 7. Verify Zero-Host-Java / Zero-Host-Dotnet Standalone Execution ==="
TEST_DIR="$STAGE/standalone-smoke"
mkdir -p "$TEST_DIR/out"
printf '[{"project":"Converio","runtime":"bundled-jlink-java-21"}]\n' > "$TEST_DIR/in.json"
env -i HOME="$HOME" PATH="/usr/bin:/bin" CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict \
  "$APP_BUNDLE/Contents/MacOS/converio-cli" convert "$TEST_DIR/in.json" --to yaml -o "$TEST_DIR/out"
grep -q "bundled-jlink-java-21" "$TEST_DIR/out/in.yaml"
echo "PASS: Bundled jlink Java 21 runtime + self-contained .NET 10 verified with empty host PATH and no JAVA_HOME!"

du -sh "$APP_BUNDLE" "$APP_BUNDLE/Contents/Resources/java-runtime"
