#!/usr/bin/env bash
# Cross-platform launcher for Converio on macOS & Linux.
# Builds the Java 21 Maven modules if needed, then runs Converio Desktop or CLI.
#
# Usage:
#   ./run.sh                         # Build (if needed) and launch Converio Desktop
#   ./run.sh --rebuild               # Force rebuild Java modules before launching
#   ./run.sh cli convert a.json --to yaml   # Run Converio CLI
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
cd "$REPO_ROOT"

# Auto-detect Homebrew Java 21 / .NET 10 on macOS if not already on PATH
if [ -z "${JAVA_HOME:-}" ] && [ -x "/usr/libexec/java_home" ]; then
  if JAVA_HOME_21="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
    export JAVA_HOME="$JAVA_HOME_21"
  fi
fi
if [ -z "${JAVA_HOME:-}" ] && [ -d "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
fi
if [ -z "${DOTNET_ROOT:-}" ] && [ -d "/opt/homebrew/opt/dotnet@10/libexec" ]; then
  export DOTNET_ROOT="/opt/homebrew/opt/dotnet@10/libexec"
fi
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}/opt/homebrew/opt/dotnet@10/bin:/usr/local/share/dotnet:/opt/homebrew/bin:$PATH"

for tool in java mvn dotnet; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "Error: '$tool' is required to build and run Converio. See README.md for prerequisites." >&2
    exit 1
  fi
done

REBUILD=0
if [ "${1:-}" = "--rebuild" ]; then
  REBUILD=1
  shift
fi

ENGINE_JAR="$REPO_ROOT/java/converio-engine/target/converio-engine.jar"
PLANNER_JAR="$REPO_ROOT/java/converio-planner/target/converio-planner.jar"

if [ "$REBUILD" -eq 1 ] || [ ! -f "$ENGINE_JAR" ] || [ ! -f "$PLANNER_JAR" ]; then
  echo "Building Java 21 modules (converio-planner + converio-engine)..."
  mvn -q -f "$REPO_ROOT/java/pom.xml" -DskipTests package
fi

if [ "${1:-}" = "cli" ]; then
  shift
  exec dotnet run --project "$REPO_ROOT/src/Converio.Cli/Converio.Cli.csproj" -c Release -- "$@"
else
  exec dotnet run --project "$REPO_ROOT/src/Converio.App/Converio.App.csproj" -c Release -- "$@"
fi
