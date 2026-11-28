"""Package only authored source, docs and release artifacts; exclude game data and tokens."""
from pathlib import Path
import zipfile

root = Path(__file__).resolve().parents[1]
version = "BBS-MCP-0.1.0"
output = root / "dist" / f"{version}.zip"
output.parent.mkdir(exist_ok=True)
files = [root / p for p in [".gitignore", "README.md", "LICENSE", "NOTICE", "settings.gradle", "gradle.properties", "gradlew", "gradlew.bat", "python/pyproject.toml", "python/uv.lock", "python/README.md", "mod/build/libs/bbs-mcp-0.1.0.jar", "mod/build/libs/bbs-mcp-0.1.0-sources.jar", "python/dist/bbs_mcp-0.1.0-py3-none-any.whl", "python/dist/bbs_mcp-0.1.0.tar.gz"]]
for directory in ["gradle/wrapper", "mod/src", "python/src", "python/tests", "docs", "examples", "scripts", "licenses"]:
    files.extend(p for p in (root / directory).rglob("*") if p.is_file() and "__pycache__" not in p.parts and p.suffix != ".pyc")
with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
    for path in sorted(set(files)):
        if not path.is_file():
            raise FileNotFoundError(path)
        archive.write(path, str(Path(version) / path.relative_to(root)))
print(output)
print(f"{output.stat().st_size:,} bytes, {len(set(files))} files")
