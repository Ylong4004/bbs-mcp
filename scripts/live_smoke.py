"""Run against a loaded singleplayer test world; only creates a unique BBS test film.

Use: python scripts/live_smoke.py --game-dir mod/run --output docs/evidence
Requires the project's Python environment and an installed, running bridge.
"""
import argparse
import asyncio
import base64
import hashlib
import json
import math
from pathlib import Path
import time
from uuid import uuid4

from bbs_mcp.bridge import Bridge, BridgeError
from bbs_mcp.animation import plan_motion


async def main(game_dir: str, output: str):
    bridge = Bridge(game_dir)
    target = Path(output)
    target.mkdir(parents=True, exist_ok=True)
    checks = []
    status = await bridge.call("status")
    assert status["world_loaded"] and status["singleplayer"], "Enter a singleplayer test world first"
    film = "bbs_mcp_smoke/" + str(uuid4())
    await bridge.call("project.create", {"film": film})
    await bridge.call("actor.create", {"film": film, "model": "player/steve", "label": "BBS MCP Smoke Actor", "position": [0, 64, 0]})
    data = await bridge.call("project.read", {"film": film})
    # Stable ids are discovered from the native serialized replay list.
    (target / "initial-project.json").write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    replays = data["data"]["replays"]
    actors = replays if isinstance(replays, list) else replays.get("values", [])
    assert actors, f"Unexpected replays format: {type(replays)}"
    actor = actors[0]["id"]
    bones = await bridge.call("model.bones", {"film": film, "actor": actor})
    (target / "bones.json").write_text(json.dumps(bones, ensure_ascii=False, indent=2), encoding="utf-8")
    names = {b["name"] for b in bones["bones"]}
    assert "right_arm" in names, names
    checks.append("real_model_and_stable_bone_read")
    rig = {"actor": actor, "bones": {"right_arm": "right_arm"}}
    edits = plan_motion("右手挥手", 60, 0, rig)
    before = time.perf_counter()
    await bridge.call("keyframes.batch", {"film": film, "edits": edits, "request_id": "wave-1"})
    checks.append("template_keys_written_to_native_bone_track")
    sampled = await bridge.call("timeline.sample", {"film": film, "frame": 10.8, "channels": [{"actor": actor, "channel": "pose.bones.right_arm"}]})
    native_value = next(iter(sampled["samples"].values()))
    assert math.isclose(native_value["r"][2], math.radians(130), abs_tol=.001), native_value
    checks.append("degrees_to_native_radians_verified")
    revision = (await bridge.call("project.read", {"film": film}))["revision"]
    bad = edits + [{"actor": "missing-actor", "channel": "x", "tick": 0, "value": 8}]
    try:
        await bridge.call("keyframes.batch", {"film": film, "edits": bad})
        raise AssertionError("Expected atomic failure")
    except BridgeError:
        pass
    assert (await bridge.call("project.read", {"film": film}))["revision"] == revision
    checks.append("bone_batch_atomicity")
    await bridge.call("rig.ik", {"film": film, "actor": actor, "tip": "right_arm", "target": "left_arm", "chain_length": 1, "enabled": False})
    await bridge.call("rig.ik", {"film": film, "actor": actor, "tip": "right_arm", "target": "", "chain_length": 1})
    checks.append("native_ik_configuration")
    if status["irlights"]:
        await bridge.call("actor.create", {"film": film, "label": "MCP Light", "position": [2, 66, 2], "form": {"id": "irlite:point_light", "intensity": 1, "radius": 8}})
        data = await bridge.call("project.read", {"film": film})
        light = data["data"]["replays"][-1]["id"]
        properties = await bridge.call("properties.list", {"film": film, "actor": light})
        assert any(p["path"] == "intensity" for p in properties["properties"])
        await bridge.call("keyframes.batch", {"film": film, "edits": [{"actor": light, "channel": "intensity", "tick": 0, "value": 1}, {"actor": light, "channel": "intensity", "tick": 60, "value": 3}]})
        checks.append("irlights_native_property_animation")
    cam = {"x": 4, "y": 66, "z": 6, "yaw": -33.6900675, "pitch": 7.9, "fov": 36, "roll": 0}
    await bridge.call("camera.keyframes", {"film": film, "duration": 61, "edits": [{"channel": c, "tick": 0, "value": v} for c, v in cam.items()]})
    await bridge.call("project.open", {"film": film})
    captures = []
    for frame in (0, 18):
        shot = await bridge.call("render.capture", {"film": film, "frame": frame, "width": 960, "height": 540})
        raw = base64.b64decode(shot.pop("png_base64"))
        assert raw.startswith(b"\x89PNG\r\n\x1a\n")
        assert shot["frame"] == frame
        file = target / f"frame-{frame}.png"
        file.write_bytes(raw)
        shot["sha256"] = hashlib.sha256(raw).hexdigest()
        captures.append(shot)
    assert captures[0]["sha256"] != captures[1]["sha256"], "Different keyed poses must produce different images"
    checks.append("real_export_texture_capture_two_distinct_frames")
    await bridge.call("project.save", {"film": film})
    exported = await bridge.call("project.export", {"film": film})
    (target / "smoke-project.json").write_text(json.dumps(exported, ensure_ascii=False, indent=2), encoding="utf-8")
    result = {"passed": True, "film": film, "status": status, "checks": checks, "captures": captures, "seconds": time.perf_counter() - before}
    (target / "live-smoke.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--game-dir", required=True)
    parser.add_argument("--output", default="docs/evidence")
    args = parser.parse_args()
    asyncio.run(main(args.game_dir, args.output))
