"""Validate the complete MCP stdio -> HTTP -> BBS -> PNG return path."""
import asyncio
import base64
import json
from pathlib import Path
import sys
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client
from mcp.types import ImageContent


async def main():
    root = Path(__file__).resolve().parents[1]
    evidence = root / "docs/evidence"
    film = json.loads((evidence / "live-smoke.json").read_text(encoding="utf-8"))["film"]
    params = StdioServerParameters(command=sys.executable, args=["-m", "bbs_mcp.server", "--game-dir", str(root / "mod/run")])
    async with stdio_client(params) as (read, write):
        async with ClientSession(read, write) as session:
            await session.initialize()
            tools = await session.list_tools()
            status = await session.call_tool("bbs_status", {})
            assert not status.isError
            capture = await session.call_tool("bbs_capture", {"film": film, "frame": 18, "width": 640, "height": 360})
            assert not capture.isError, capture
            images = [item for item in capture.content if isinstance(item, ImageContent)]
            assert len(images) == 1 and base64.b64decode(images[0].data).startswith(b"\x89PNG")
            result = {"passed": True, "tool_count": len(tools.tools), "image_content_count": len(images), "mime_type": images[0].mimeType, "film": film}
            (evidence / "mcp-stdio-live.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
            print(json.dumps(result, indent=2))


if __name__ == "__main__":
    asyncio.run(main())
