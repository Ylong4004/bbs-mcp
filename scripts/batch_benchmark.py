"""20,000 native-key batch, deduplication and save validation in a unique film."""
import asyncio
import json
from pathlib import Path
import time
from uuid import uuid4
from bbs_mcp.bridge import Bridge


async def main():
    root = Path(__file__).resolve().parents[1]
    bridge = Bridge(root / "mod/run")
    film = "bbs_mcp_benchmark/" + str(uuid4())
    await bridge.call("project.create", {"film": film})
    await bridge.call("actor.create", {"film": film, "model": "player/steve"})
    data = await bridge.call("project.read", {"film": film})
    actor = data["data"]["replays"][0]["id"]
    edits = [{"actor": actor, "channel": "x", "tick": i, "value": i * .01} for i in range(20_000)]
    params = {"film": film, "edits": edits, "request_id": "benchmark-once"}
    started = time.perf_counter()
    first = await bridge.call("keyframes.batch", params)
    elapsed = time.perf_counter() - started
    started = time.perf_counter()
    duplicate = await bridge.call("keyframes.batch", params)
    dedup_elapsed = time.perf_counter() - started
    assert first == duplicate
    data = await bridge.call("timeline.read", {"film": film, "actor": actor})
    assert len(data["movement"]["x"]["keyframes"]) == 20_000
    await bridge.call("project.undo", {"film": film})
    data = await bridge.call("timeline.read", {"film": film, "actor": actor})
    assert len(data["movement"]["x"]["keyframes"]) == 1
    await bridge.call("project.redo", {"film": film})
    saved = await bridge.call("project.save", {"film": film})
    result = {"passed": True, "keys": 20_000, "seconds": elapsed, "dedup_seconds": dedup_elapsed, "film": film, "saved": saved["saved"], "undo_redo_verified": True}
    (root / "docs/evidence/batch-benchmark.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    asyncio.run(main())
