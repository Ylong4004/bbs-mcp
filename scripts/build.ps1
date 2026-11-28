param([string]$GameDir = 'D:\PCL2\MinecraftPcl\versions\1.21.11-Fabric 0.20.1')
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    throw 'Set JAVA_HOME to a Java 21 JDK.'
}
# Use the Windows trust store without disabling certificate checks.
if (-not $env:JAVA_TOOL_OPTIONS) {
    $env:JAVA_TOOL_OPTIONS = '-Djavax.net.ssl.trustStoreType=Windows-ROOT -Djavax.net.ssl.trustStore=NONE'
}
Push-Location $projectRoot
try {
    & .\gradlew.bat :mod:build "-PgameDir=$GameDir" --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Fabric build failed.' }
    Push-Location (Join-Path $projectRoot 'python')
    try {
        & uv sync --locked --python 3.11
        if ($LASTEXITCODE -ne 0) { throw 'Python dependency installation failed.' }
        & uv run pytest -q
        if ($LASTEXITCODE -ne 0) { throw 'Python tests failed.' }
        & uv build
        if ($LASTEXITCODE -ne 0) { throw 'Python packaging failed.' }
    } finally { Pop-Location }
} finally { Pop-Location }
