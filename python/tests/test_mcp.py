import sys
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client


async def test_real_sdk_stdio_handshake_and_offline_tool():
    params = StdioServerParameters(command=sys.executable, args=["-m", "bbs_mcp.server"])
    async with stdio_client(params) as (read, write):
        async with ClientSession(read, write) as session:
            info = await session.initialize()
            assert info.serverInfo.name == "BBS MCP"
            tools = await session.list_tools()
            names = {tool.name for tool in tools.tools}
            assert {"bbs_keyframes", "bbs_capture", "bbs_animate", "bbs_bones"} <= names
            result = await session.call_tool("bbs_ik_solve", {"root": [0, 0, 0], "target": [2, 0, 0], "length_a": 2, "length_b": 2})
            assert not result.isError
