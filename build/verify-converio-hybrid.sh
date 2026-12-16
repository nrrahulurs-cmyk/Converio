#!/usr/bin/env bash
# End-to-end reproducible verification script for the Converio Java 21 + .NET 10 hybrid build.
# Builds Java 21 Maven planner + .NET 10 solution, runs JUnit 5, xUnit Core/Platform/CLI/CleanNoNetwork
# and live 49-engine full-graph differential parity tests, and smoke-tests CLI + Desktop App under
# CONVERIO_JAVA_PLANNER=strict.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

if [ -d "/opt/homebrew/opt/dotnet@10/bin" ]; then
  export DOTNET_ROOT="${DOTNET_ROOT:-/opt/homebrew/opt/dotnet@10/libexec}"
  export PATH="/opt/homebrew/opt/dotnet@10/bin:$PATH"
fi

echo "=== 1. Toolchain Versions ==="
dotnet --version
java -version 2>&1 | head -n 1
mvn -version | head -n 1

echo "=== 2. Build & Test Java 21 Maven Reactor (converio-planner + converio-engine) ==="
mvn -q -f java/pom.xml test package
java -jar java/converio-planner/target/converio-planner.jar --version
java -jar java/converio-engine/target/converio-engine.jar --version

echo "=== 3. Build .NET 10 Solution (Release) ==="
dotnet build Converio.slnx -c Release -v minimal --nologo

echo "=== 4. Core Tests + Synthetic Differential Parity ==="
dotnet test tests/Converio.Core.Tests/Converio.Core.Tests.csproj --no-build -c Release --nologo

echo "=== 5. Platform Tests ==="
dotnet test tests/Converio.Platform.Tests/Converio.Platform.Tests.csproj --no-build -c Release --nologo

echo "=== 6. Zero-Network IL Invariant, Live Full-Graph Parity & Java Engine Integration ==="
dotnet test tests/Converio.Engines.Tests/Converio.Engines.Tests.csproj --no-build -c Release --nologo \
  --filter 'FullyQualifiedName~CleanNoNetworkTests|FullyQualifiedName~HybridJavaEngineGraphParityTests|FullyQualifiedName~JavaEngineConverterTests' \
  --logger "console;verbosity=normal"

echo "=== 7. Full CLI Test Suite under CONVERIO_JAVA_PLANNER=strict ==="
CONVERIO_JAVA_PLANNER=strict dotnet test tests/Converio.Cli.Tests/Converio.Cli.Tests.csproj --no-build -c Release --nologo

echo "=== 8. Converio Rebrand, Updater Safety, i18n Key Parity & UpdateService Tests ==="
dotnet test tests/Converio.App.Tests/Converio.App.Tests.csproj --no-build -c Release --nologo \
  --filter 'FullyQualifiedName~ConverioRebrandAndUpdaterTests|FullyQualifiedName~LocalizationResourceTests|FullyQualifiedName~ListSearchTests|FullyQualifiedName~WhatsNewTests|FullyQualifiedName~UpdateServiceTests'

echo "=== 9. Live End-to-End CLI Smoke (CONVERIO_JAVA_PLANNER=strict + CONVERIO_JAVA_ENGINE=strict) ==="
SMOKE_DIR=$(mktemp -d /tmp/converio-full-hybrid.XXXXXX)
mkdir -p "$SMOKE_DIR/data" "$SMOKE_DIR/out"
printf '[{"name":"Converio","engine":"Java 21"}]\n' > "$SMOKE_DIR/sample.json"
printf 'Converio C# fallback smoke test\n' > "$SMOKE_DIR/note.txt"
CONVERIO_DATA_DIR="$SMOKE_DIR/data" CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict \
  ./src/Converio.Cli/bin/Release/net10.0/converio-cli convert "$SMOKE_DIR/sample.json" --to yaml -o "$SMOKE_DIR/out"
CONVERIO_DATA_DIR="$SMOKE_DIR/data" CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict \
  ./src/Converio.Cli/bin/Release/net10.0/converio-cli convert "$SMOKE_DIR/out/sample.yaml" --to csv -o "$SMOKE_DIR/out"
CONVERIO_DATA_DIR="$SMOKE_DIR/data" CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict \
  ./src/Converio.Cli/bin/Release/net10.0/converio-cli convert "$SMOKE_DIR/note.txt" --to hwpx -o "$SMOKE_DIR/out"
rm -rf "$SMOKE_DIR"

echo "=== 10. Live Desktop App Launch & Clean Shutdown under CONVERIO_JAVA_PLANNER=strict ==="
python3 - <<'PY'
import os, pathlib, signal, subprocess, tempfile, time

env = os.environ.copy()
env['CONVERIO_JAVA_PLANNER'] = 'strict'

with tempfile.TemporaryDirectory(prefix='converio-gui-strict-') as td:
    data_dir = pathlib.Path(td) / 'data'
    data_dir.mkdir()
    env['FILEE_DATA_DIR'] = str(data_dir)
    app = str(pathlib.Path('src/Converio.App/bin/Release/net10.0/Converio').resolve())
    log_path = pathlib.Path(td) / 'startup.log'
    cmd = [app, '--settings', '--install-engines=', '--context-menu=off', '--start-with-system=off']
    with log_path.open('w') as log:
        proc = subprocess.Popen(cmd, stdout=log, stderr=subprocess.STDOUT, env=env, start_new_session=True)
        try:
            time.sleep(6)
            if proc.poll() is not None:
                raise RuntimeError(f'Desktop app exited early ({proc.returncode}):\n' + log_path.read_text(errors='replace'))
            r2 = subprocess.run([app], env=env, capture_output=True, text=True, timeout=20)
            if r2.returncode != 0:
                raise RuntimeError(f'Second launch handover failed ({r2.returncode})')
            quitter = subprocess.Popen([app, '--quit'], env=env)
            deadline = time.monotonic() + 25
            while quitter.poll() is None:
                proc.poll()
                if time.monotonic() > deadline:
                    quitter.kill()
                    raise RuntimeError('--quit timed out')
                time.sleep(0.1)
            if quitter.returncode != 0 or proc.wait(timeout=20) != 0:
                raise RuntimeError('Desktop app did not exit cleanly')
            print('Desktop App strict hybrid lifecycle: PASS (startup + handover + clean --quit)')
        finally:
            if proc.poll() is None:
                os.killpg(proc.pid, signal.SIGTERM)
                proc.wait(timeout=10)
PY

echo "=== Converio Hybrid Verification Complete ==="
