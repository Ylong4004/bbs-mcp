from __future__ import annotations

import argparse
import json
import os
from typing import Any, Literal
from uuid import uuid4

from mcp.server.fastmcp import FastMCP
from mcp.types import ImageContent, TextContent
from .bridge import Bridge
from .animation import plan_motion, make_clip, validate_clip, clip_to_edits, mirror_clip, loop_clip, retime_clip, blend_clips, two_bone_ik

mcp = FastMCP("BBS MCP", instructions="直接编辑BBS FS原生时间轴。先读取工程和实际骨骼/属性，使用稳定角色ID。时间单位tick(20/秒)，rotate为角度；原生r为弧度。批量操作先在副本验证并留备份；截图前保存/设定摄像机，截图后检查真实图像再迭代。自然语言模板仅辅助基础动作，复杂动作由你设计并通过批量关键帧实现。")


def bridge() -> Bridge:
    return Bridge()


@mcp.tool()
async def bbs_status() -> dict:
    """检查Minecraft、BBS、Addon API版本、世界状态及支持的方法。"""
    return await bridge().call("status")


@mcp.tool()
async def bbs_projects() -> dict:
    """列出当前单人世界的BBS工程；主菜单时读取本地工程库。"""
    return await bridge().call("project.list")


@mcp.tool()
async def bbs_project(action: Literal["read", "create", "open", "save", "backup", "export", "import", "undo", "redo"], film: str, data: dict | None = None) -> dict:
    """工程管理。read返回完整BBS数据及稳定角色ID；import使用export.data替换已存在工程，并自动备份。save写入BBS压缩.dat。undo/redo保留手动修改冲突。"""
    params: dict[str, Any] = {"film": film}
    if data is not None:
        params["data"] = data
    return await bridge().call(f"project.{action}", params)


@mcp.tool()
async def bbs_actor(action: Literal["create", "delete"], film: str, actor: str = "", label: str = "Actor", model: str = "player/steve", position: list[float] | None = None, form: dict | None = None) -> dict:
    """创建/删除角色。模型先从bbs_models读取；自定义/灯光Form可传BBS原生form对象。返回稳定角色ID。"""
    p = {"film": film, "actor": actor, "label": label, "model": model, "position": position or [0, 0, 0]}
    if form is not None:
        p["form"] = form
    return await bridge().call(f"actor.{action}", p)


@mcp.tool()
async def bbs_models() -> dict:
    """列出BBS当前可用模型资源ID。"""
    return await bridge().call("model.list")


@mcp.tool()
async def bbs_bones(film: str, actor: str, form_path: str = "") -> dict:
    """读取实际骨骼名、父子关系、静止位置和基础姿态。body part使用稳定form_path。不要猜骨骼名。"""
    return await bridge().call("model.bones", {"film": film, "actor": actor, "form_path": form_path})


@mcp.tool()
async def bbs_properties(film: str, actor: str, values: dict | None = None) -> dict:
    """values省略时列出Form实际属性及可动画性；否则批量设置静态属性。IRLights也用此接口发现/设置intensity、radius、color等实际属性。"""
    p = {"film": film, "actor": actor}
    if values is not None:
        p["values"] = values
    return await bridge().call("properties.list" if values is None else "properties.set", p)


@mcp.tool()
async def bbs_timeline(film: str, actor: str) -> dict:
    """读取角色移动和全部属性/骨骼关键帧轨道，以及BBS实际支持的插值类型。"""
    return await bridge().call("timeline.read", {"film": film, "actor": actor})


@mcp.tool()
async def bbs_keyframes(film: str, edits: list[dict], expected_revision: str | None = None, request_id: str | None = None) -> dict:
    """原子批量创建/修改/删除1..20000关键帧。每项{actor,channel,tick,value,interp?,op?:set|delete,handles?:{lx,ly,rx,ry}}。位置channel:x/y/z(方块)；骨骼channel:pose.bones.实际骨骼名，value:{translate:[x,y,z](模型像素),rotate:[x,y,z](角度),scale:[1,1,1]}。也支持BBS原生value及IK目标/灯光属性轨道。expected_revision防覆盖手动改动；request_id用于同批重试去重。"""
    p = {"film": film, "edits": edits, "request_id": request_id or str(uuid4())}
    if expected_revision is not None:
        p["expected_revision"] = expected_revision
    return await bridge().call("keyframes.batch", p)


@mcp.tool()
async def bbs_pose(film: str, actor: str, frame: float, bones: dict, form_path: str = "", interpolation: str = "sine_inout") -> dict:
    """在指定tick一次K多个FK骨骼。bones={实际骨骼名:{translate?,rotate?,scale?}}；rotate为度。轨道是叠加于模型基础动作的姿态偏移。"""
    prefix = form_path + "/" if form_path else ""
    edits = [{"actor": actor, "channel": prefix + "pose.bones." + bone, "tick": frame, "value": value, "interp": interpolation} for bone, value in bones.items()]
    return await bbs_keyframes(film, edits)


@mcp.tool()
async def bbs_sample(film: str, frame: float, channels: list[dict]) -> dict:
    """使用BBS原生求值器批量采样轨道。channels=[{actor,channel}]。返回关键帧轨道值，不代表IK/物理后的最终世界矩阵。"""
    return await bridge().call("timeline.sample", {"film": film, "frame": frame, "channels": channels})


@mcp.tool()
async def bbs_seek(film: str, frame: float) -> dict:
    """直接打开BBS工程并暂停定位指定tick，供继续手动编辑。"""
    return await bridge().call("timeline.seek", {"film": film, "frame": frame})


@mcp.tool()
async def bbs_camera(film: str, edits: list[dict], duration: int = 100, clip: int = -1, layer: int = 8) -> dict:
    """批量K摄像机。clip=-1新建原生KeyframeClip；其他值为camera数组索引。edits={channel:x/y/z/yaw/pitch/roll/fov/distance,tick,value,interp?}。角度为度，时间为clip局部tick。"""
    return await bridge().call("camera.keyframes", {"film": film, "edits": edits, "duration": duration, "clip": clip, "layer": layer})


@mcp.tool()
async def bbs_capture(film: str, frame: float, width: int = 1280, height: int = 720) -> list[TextContent | ImageContent]:
    """渲染指定tick并返回真实PNG图像及revision，供视觉检查姿态/穿模/构图。需要已进入单人世界且工程有摄像机；会打开BBS编辑器并停留在指定帧。最多8M像素。"""
    result = await bridge().call("render.capture", {"film": film, "frame": frame, "width": width, "height": height})
    png = result.pop("png_base64")
    return [TextContent(type="text", text=json.dumps(result, ensure_ascii=False)), ImageContent(type="image", data=png, mimeType="image/png")]


@mcp.tool()
async def bbs_animate(description: str, duration: float, rig: dict, start: float = 0, film: str | None = None, apply: bool = False) -> dict:
    """中文/英文基础动作模板：挥手/walk/idle/bow/jump。rig={actor:稳定ID,bones:{root/body/head/left_arm/right_arm/left_leg/right_leg:实际骨骼名}}，必须显式映射。默认返回可审查clip，apply=true且给film时一次批量写入。复杂语义由Codex自行编排关键帧；模板不支持时明确报错。"""
    edits = plan_motion(description, duration, 0, rig)
    clip = make_clip(edits, duration, metadata={"description": description, "planner": "deterministic-template"})
    if apply:
        if not film:
            raise ValueError("apply=true需要film")
        return await bbs_keyframes(film, clip_to_edits(clip, start))
    return {"clip": clip, "start": start}


@mcp.tool()
def bbs_motion_transform(operation: Literal["mirror", "loop", "retime", "blend", "validate"], clip: dict, options: dict | None = None, second: dict | None = None) -> dict:
    """离线计算中性motion/v1动作片段。mirror options:{bone_pairs,axis}; loop:{count,close,ping_pong}; retime:{factor}; blend:{weight,sample_step},另传second。结果用bbs_import_motion写入。"""
    p = options or {}
    if operation == "mirror": return mirror_clip(clip, p.get("bone_pairs", {}), p.get("axis", "x"))
    if operation == "loop": return loop_clip(clip, p.get("count", 2), close=p.get("close", False), ping_pong=p.get("ping_pong", False))
    if operation == "retime": return retime_clip(clip, p.get("factor", 1))
    if operation == "blend": return blend_clips(clip, second, p.get("weight", .5), p.get("sample_step", 1))
    return validate_clip(clip)


@mcp.tool()
async def bbs_import_motion(film: str, clip: dict, start: float = 0, actor_map: dict | None = None) -> dict:
    """批量导入bbs-mcp.motion/v1中性动画；预留Kimodo/视频动捕/Blockbench转换入口。适配方先完成坐标/骨架/单位转换；tick_rate必须20，actor_map绑定实际角色稳定ID。"""
    normalized = validate_clip(clip)
    if normalized["tick_rate"] != 20:
        raise ValueError("先把动作转换为20 tick/秒再导入")
    return await bbs_keyframes(film, clip_to_edits(normalized, start, actor_map))


@mcp.tool()
def bbs_ik_solve(root: list[float], target: list[float], length_a: float, length_b: float, pole: list[float] | None = None, stretch: bool = False) -> dict:
    """两骨骼IK几何求解，返回关节位置；骨骼本地轴需由rig适配后K帧。BBS原生IK目标可直接用关键帧批量接口写入ik_targets轨道。"""
    return two_bone_ik(root, target, length_a, length_b, pole or [0, 0, 1], stretch=stretch)


@mcp.tool()
async def bbs_ik_configure(film: str, actor: str, tip: str, target: str, pole: str = "", chain_length: int = 2, weight: float = 1, enabled: bool = True, stretch: bool = False, form_path: str = "") -> dict:
    """配置BBS原生IK链。tip/target/pole必须是模型实际骨骼名；target空字符串清除链。目标控制骨骼需要在模型中存在。动态目标可再用bbs_ik_target绑定其他角色骨骼。"""
    return await bridge().call("rig.ik", {"film": film, "actor": actor, "tip": tip, "target": target, "pole": pole, "chain_length": chain_length, "weight": weight, "enabled": enabled, "stretch": stretch, "form_path": form_path})


@mcp.tool()
async def bbs_ik_target(film: str, actor: str, controller: str, frame: float, target_actor: str, attachment: str = "", pole: bool = False, form_path: str = "") -> dict:
    """K原生IK/极向目标Anchor。controller是已配置IK链的tip骨骼；target_actor是同工程实际稳定ID，attachment是目标骨骼路径，空为角色根。目标角色可用位置关键帧充当运动控制器。"""
    channel = (form_path + "/" if form_path else "") + ("pole_targets/" if pole else "ik_targets/") + controller
    value = {"actor": target_actor, "attachment": attachment, "inheritPosition": True, "inheritRotation": True, "inheritScale": True}
    return await bbs_keyframes(film, [{"actor": actor, "channel": channel, "tick": frame, "value": value}])


@mcp.tool()
async def bbs_native_loop(film: str, channels: list[dict], start: float, source_end: float, end: float, loop_id: str = "bbs-mcp-loop") -> dict:
    """创建BBS原生可编辑循环块。channels=[{actor,channel}]；start<source_end<=end。"""
    return await bridge().call("animation.loop", {"film": film, "channels": channels, "start": start, "source_end": source_end, "end": end, "loop_id": loop_id})


@mcp.prompt()
def animate_scene(description: str) -> str:
    return f"为BBS制作动画：{description}\n先调用bbs_status/bbs_projects、bbs_project(read)，查询实际骨骼和属性。设计按20 tick/秒的动作节奏，批量K帧；每次使用revision保护。基础动作可用bbs_animate预览。构建摄像机后用bbs_capture检查多个关键姿态。图像中发现的问题需修正再截图。最后保存工程，并报告已验证与未验证的效果。"


def main() -> None:
    parser = argparse.ArgumentParser(description="BBS MCP stdio server — 歪浪Ylong")
    parser.add_argument("--game-dir", help="Minecraft版本游戏目录，内含config/bbs-mcp.json")
    args = parser.parse_args()
    if args.game_dir:
        os.environ["BBS_MCP_GAME_DIR"] = args.game_dir
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
