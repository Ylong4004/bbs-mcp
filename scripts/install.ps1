param(
    [string]$GameDir = 'D:\PCL2\MinecraftPcl\versions\1.21.11-Fabric 0.20.1',
    [switch]$SkipBuild
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$resolvedGame = (Resolve-Path -LiteralPath $GameDir).Path
$mods = Join-Path $resolvedGame 'mods'
if (-not (Test-Path -LiteralPath (Join-Path $mods 'bbs-2.7-1.21.11.jar'))) { throw 'BBS FS 2.7 for 1.21.11 was not found.' }
if (-not $SkipBuild) { & (Join-Path $PSScriptRoot 'build.ps1') -GameDir $resolvedGame }
$jar = Join-Path $projectRoot 'mod\build\libs\bbs-mcp-0.1.0.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Build the mod first.' }
$destination = Join-Path $mods 'bbs-mcp-0.1.0.jar'
if ((Test-Path -LiteralPath $destination) -and (Get-FileHash -LiteralPath $destination).Hash -ne (Get-FileHash -LiteralPath $jar).Hash) {
    $backupDir = Join-Path $resolvedGame 'backups\bbs-mcp-installer'
    New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
    Copy-Item -LiteralPath $destination -Destination (Join-Path $backupDir ((Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.jar'))
}
Copy-Item -LiteralPath $jar -Destination $destination -Force
$toolsDir = Join-Path $resolvedGame 'bbs-mcp'
New-Item -ItemType Directory -Path $toolsDir -Force | Out-Null
foreach ($name in @('README.md', 'LICENSE', 'NOTICE')) { Copy-Item -LiteralPath (Join-Path $projectRoot $name) -Destination $toolsDir -Force }
foreach ($name in @('docs', 'examples')) { Copy-Item -LiteralPath (Join-Path $projectRoot $name) -Destination $toolsDir -Recurse -Force }
$serverDir = Join-Path $toolsDir 'server'
New-Item -ItemType Directory -Path $serverDir -Force | Out-Null
foreach ($name in @('pyproject.toml', 'uv.lock', 'README.md')) { Copy-Item -LiteralPath (Join-Path $projectRoot ('python\' + $name)) -Destination $serverDir -Force }
Copy-Item -LiteralPath (Join-Path $projectRoot 'python\src') -Destination $serverDir -Recurse -Force
Get-FileHash -LiteralPath $destination -Algorithm SHA256 | Select-Object Path,Hash
Write-Output 'Installed. Restart this Minecraft version. Configure MCP using examples/codex.toml.'
