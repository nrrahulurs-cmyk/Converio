# Cross-platform launcher for Converio on Windows (PowerShell).
# Builds the Java 21 Maven modules if needed, then runs Converio Desktop or CLI.
#
# Usage:
#   .\run.ps1                              # Build (if needed) and launch Converio Desktop
#   .\run.ps1 -Rebuild                     # Force rebuild Java modules before launching
#   .\run.ps1 cli convert a.json --to yaml # Run Converio CLI

param(
    [switch]$Rebuild,
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$PassThruArgs
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $RepoRoot

foreach ($tool in @("java", "mvn", "dotnet")) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
        Write-Error "'$tool' is required to build and run Converio. See README.md for prerequisites."
        exit 1
    }
}

$EngineJar = Join-Path $RepoRoot "java\converio-engine\target\converio-engine.jar"
$PlannerJar = Join-Path $RepoRoot "java\converio-planner\target\converio-planner.jar"

if ($Rebuild -or -not (Test-Path $EngineJar) -or -not (Test-Path $PlannerJar)) {
    Write-Host "Building Java 21 modules (converio-planner + converio-engine)..."
    & mvn -q -f (Join-Path $RepoRoot "java\pom.xml") -DskipTests package
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

if ($PassThruArgs.Count -gt 0 -and $PassThruArgs[0] -eq "cli") {
    $CliArgs = if ($PassThruArgs.Count -gt 1) { $PassThruArgs[1..($PassThruArgs.Count - 1)] } else { @() }
    & dotnet run --project (Join-Path $RepoRoot "src\Converio.Cli\Converio.Cli.csproj") -c Release -- @CliArgs
    exit $LASTEXITCODE
} else {
    & dotnet run --project (Join-Path $RepoRoot "src\Converio.App\Converio.App.csproj") -c Release -- @PassThruArgs
    exit $LASTEXITCODE
}
