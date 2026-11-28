import json
import httpx
import pytest
from bbs_mcp.bridge import Bridge, BridgeError


@pytest.fixture
def game(tmp_path, monkeypatch):
    (tmp_path / "config").mkdir()
    (tmp_path / "config/bbs-mcp.json").write_text(json.dumps({"port": 18771, "token": "a" * 64}))
    monkeypatch.delenv("BBS_MCP_URL", raising=False)
    monkeypatch.delenv("BBS_MCP_TOKEN", raising=False)
    return tmp_path


async def test_authenticated_roundtrip(game):
    def handler(request):
        assert request.headers["authorization"] == "Bearer " + "a" * 64
        body = json.loads(request.content)
        assert body["params"]["film"] == "中文工程"
        return httpx.Response(200, json={"id": body["id"], "result": {"saved": True}})
    result = await Bridge(game, transport=httpx.MockTransport(handler)).call("project.save", {"film": "中文工程"})
    assert result == {"saved": True}


async def test_bridge_errors_preserved(game):
    result = httpx.MockTransport(lambda r: httpx.Response(200, json={"error": {"code": "conflict", "message": "keep manual changes"}}))
    with pytest.raises(BridgeError, match="conflict"):
        await Bridge(game, transport=result).call("project.undo")


def test_credentials_never_sent_to_remote_host(game, monkeypatch):
    monkeypatch.setenv("BBS_MCP_URL", "http://example.com/api")
    with pytest.raises(BridgeError, match="127.0.0.1"):
        Bridge(game).connection()


async def test_wrong_request_id_rejected(game):
    transport = httpx.MockTransport(lambda r: httpx.Response(200, json={"id": "wrong", "result": {}}))
    with pytest.raises(BridgeError, match="ID"):
        await Bridge(game, transport=transport).call("status")
