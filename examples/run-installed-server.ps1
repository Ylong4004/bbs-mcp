$ErrorActionPreference = 'Stop'
# When this file is inside <game>/bbs-mcp/examples, the source is in ../server.
$installedRoot = Split-Path -Parent $PSScriptRoot
$gameDir = Split-Path -Parent $installedRoot
$env:PYTHONUTF8 = '1'
& uv --directory (Join-Path $installedRoot 'server') run --frozen --no-dev bbs-mcp --game-dir $gameDir
exit $LASTEXITCODE
