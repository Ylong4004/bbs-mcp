"""Authenticated, bounded loopback transport. Never prints protocol data or credentials."""
from __future__ import annotations

import json
import os
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4

import httpx


class BridgeError(RuntimeError):
    pass


class Bridge:
    def __init__(self, game_dir: str | Path | None = None, *, transport=None):
        self.game_dir = Path(game_dir or os.environ.get("BBS_MCP_GAME_DIR", ".")).resolve()
        self.transport = transport

    def connection(self) -> tuple[str, str]:
        config_path = self.game_dir / "config" / "bbs-mcp.json"
        config = {}
        if config_path.is_file():
            try:
                config = json.loads(config_path.read_text(encoding="utf-8-sig"))
            except (ValueError, OSError) as exc:
                raise BridgeError(f"无法读取桥接配置: {config_path}") from exc
        token = os.environ.get("BBS_MCP_TOKEN", config.get("token", ""))
        url = os.environ.get("BBS_MCP_URL", f"http://127.0.0.1:{config.get('port', 18771)}/api")
        parsed = urlsplit(url)
        if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or
                parsed.username or parsed.password or parsed.path != "/api" or parsed.query or parsed.fragment):
            raise BridgeError("BBS_MCP_URL 必须是 http://127.0.0.1:<port>/api")
        if not isinstance(token, str) or len(token) < 32:
            raise BridgeError(f"未找到有效token。先安装模组并启动游戏，检查 {config_path}")
        return url, token

    async def call(self, method: str, params: dict | None = None) -> dict:
        url, token = self.connection()
        payload = {"id": str(uuid4()), "method": method, "params": params or {}}
        raw = json.dumps(payload, ensure_ascii=False, allow_nan=False).encode("utf-8")
        if len(raw) > 8 * 1024 * 1024:
            raise BridgeError("请求超过8MiB，请减少单次关键帧数量")
        try:
            async with httpx.AsyncClient(timeout=httpx.Timeout(50, connect=3), trust_env=False, transport=self.transport) as client:
                async with client.stream("POST", url, content=raw, headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"}) as response:
                    chunks, size = [], 0
                    async for chunk in response.aiter_bytes():
                        size += len(chunk)
                        if size > 64 * 1024 * 1024:
                            raise BridgeError("桥接响应超过64MiB，请缩小读取范围或截图")
                        chunks.append(chunk)
                    data = json.loads(b"".join(chunks))
                    if "error" in data:
                        error = data["error"]
                        raise BridgeError(f"{error.get('code', 'bridge_error')}: {error.get('message', '未知错误')}")
                    response.raise_for_status()
                    if data.get("id") != payload["id"] or "result" not in data:
                        raise BridgeError("桥接返回的请求ID或响应格式不匹配")
                    return data["result"]
        except httpx.ConnectError as exc:
            raise BridgeError("无法连接BBS MCP。请确认游戏已启动、模组已加载，并检查游戏日志中的 BBS MCP ready") from exc
        except httpx.TimeoutException as exc:
            raise BridgeError("游戏响应超时。请先读取工程状态再重试，避免重复创建动作") from exc
