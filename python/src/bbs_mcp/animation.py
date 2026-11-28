"""Offline motion/v1 adapters. Tick rate 20; friendly transform rotations are degrees.

Pure functions preserve inputs. Foreign motion capture coordinate conversion is the
adapter's responsibility; this module never guesses a model's bone names or axes.
"""
from __future__ import annotations

from bisect import bisect_right
from copy import deepcopy
from collections.abc import Mapping
import math
import re

SCHEMA = "bbs-mcp.motion/v1"
MAX_KEYS = 20_000


class AnimationError(ValueError):
    pass


def number(value, name="number"):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        raise AnimationError(f"{name}必须是有限数值")
    return float(value)


def positive(value, name="number"):
    v = number(value, name)
    if v <= 0:
        raise AnimationError(f"{name}必须大于0")
    return v


def vec3(value):
    if not isinstance(value, (list, tuple)) or len(value) != 3:
        raise AnimationError("向量必须有3个数值")
    return [number(v) for v in value]


def text(value, label):
    if not isinstance(value, str) or not value.strip():
        raise AnimationError(f"{label}需要非空字符串")
    return value


def valid_value(value):
    if isinstance(value, bool) or isinstance(value, str):
        return
    if isinstance(value, (float, int)):
        number(value)
    elif isinstance(value, list):
        for v in value:
            valid_value(v)
    elif isinstance(value, dict):
        for k, v in value.items():
            text(k, "JSON key")
            valid_value(v)
    else:
        raise AnimationError("动作数据仅接受非null JSON值")


def make_clip(edits, duration=None, tick_rate=20, metadata=None):
    normalized = {}
    for i, e in enumerate(edits):
        if i >= MAX_KEYS:
            raise AnimationError("动作最多20000关键帧")
        if not isinstance(e, dict) or e.get("op", "set") != "set":
            raise AnimationError("中性动作只包含set关键帧")
        t = number(e.get("tick"), "tick")
        if not 0 <= t <= 10_000_000:
            raise AnimationError("tick超出0..10000000")
        a, c = text(e.get("actor"), "actor"), text(e.get("channel"), "channel")
        interp = e.get("interp", "linear")
        if interp not in ("linear", "sine_inout"):
            raise AnimationError("中性动作计算目前支持linear/sine_inout；BBS批量接口另支持其原生全部曲线")
        valid_value(e.get("value"))
        normalized[a, c, t] = {"actor": a, "channel": c, "tick": t, "value": deepcopy(e["value"]), "interp": interp, "op": "set"}
    keys = [normalized[k] for k in sorted(normalized)]
    end = max((e["tick"] for e in keys), default=0)
    duration = end if duration is None else number(duration, "duration")
    if duration < end or duration < 0 or duration > 10_000_000:
        raise AnimationError("duration必须覆盖所有关键帧，且不超过10000000")
    if metadata is not None:
        valid_value(metadata)
    return {"schema": SCHEMA, "tick_rate": positive(tick_rate), "duration": duration, "edits": keys, "metadata": deepcopy(metadata or {})}


def validate_clip(clip):
    if not isinstance(clip, dict) or clip.get("schema") != SCHEMA:
        raise AnimationError(f"需要{SCHEMA}")
    return make_clip(clip.get("edits", []), clip.get("duration"), clip.get("tick_rate", 20), clip.get("metadata"))


def clip_to_edits(clip, start=0, actor_map=None):
    result = validate_clip(clip)["edits"]
    start = number(start)
    if start < 0:
        raise AnimationError("start不可为负")
    for e in result:
        e["tick"] += start
        if e["tick"] > 10_000_000:
            raise AnimationError("偏移后的tick超出范围")
        if actor_map and e["actor"] in actor_map:
            e["actor"] = text(actor_map[e["actor"]], "actor_map")
    return result


def retime_clip(clip, factor):
    source = validate_clip(clip)
    factor = positive(factor)
    for e in source["edits"]:
        e["tick"] *= factor
    return make_clip(source["edits"], source["duration"] * factor, source["tick_rate"], source["metadata"])


def mirror_clip(clip, bone_pairs, axis="x"):
    source = validate_clip(clip)
    if axis not in "xyz" or len(axis) != 1:
        raise AnimationError("axis必须为x/y/z")
    swaps = {}
    for a, b in bone_pairs.items():
        text(a, "bone"); text(b, "bone")
        if (a in swaps and swaps[a] != b) or (b in swaps and swaps[b] != a):
            raise AnimationError("镜像骨骼映射有歧义")
        swaps[a], swaps[b] = b, a
    index = "xyz".index(axis)
    for e in source["edits"]:
        prefix, marker, bone = e["channel"].partition("pose.bones.")
        if marker:
            e["channel"] = prefix + marker + swaps.get(bone, bone)
        v = e["value"]
        if isinstance(v, dict):
            if any(k in v for k in ("r", "q", "t")):
                raise AnimationError("镜像前请将原生r/q/t转换为友好的rotate/translate格式")
            if "translate" in v:
                v["translate"] = vec3(v["translate"])
                v["translate"][index] *= -1
            if "rotate" in v:
                v["rotate"] = [n if i == index else -n for i, n in enumerate(vec3(v["rotate"]))]
        elif e["channel"] == axis:
            e["value"] = -number(v)
    return make_clip(source["edits"], source["duration"], source["tick_rate"], source["metadata"])


def tracks(clip):
    result = {}
    for e in clip["edits"]:
        result.setdefault((e["actor"], e["channel"]), []).append(e)
    return result


def mix(a, b, weight, angle=False):
    if isinstance(a, bool) or isinstance(b, bool):
        if type(a) != type(b):
            raise AnimationError("混合值类型不一致")
        return a if weight < .5 else b
    if isinstance(a, (int, float)) and isinstance(b, (int, float)):
        delta = b - a
        if angle:
            delta = (delta + 180) % 360 - 180
        return a + weight * delta
    if isinstance(a, dict) and isinstance(b, dict) and a.keys() == b.keys():
        if "q" in a:
            raise AnimationError("混合原生四元数前请通过rig适配器转换")
        return {k: mix(a[k], b[k], weight, k == "rotate") for k in a}
    if isinstance(a, list) and isinstance(b, list) and len(a) == len(b):
        return [mix(x, y, weight, angle) for x, y in zip(a, b)]
    if type(a) == type(b) and isinstance(a, str):
        return a if weight < .5 else b
    raise AnimationError("混合值类型或维度不一致")


def sample(keys, tick):
    if tick <= keys[0]["tick"]:
        return deepcopy(keys[0]["value"])
    if tick >= keys[-1]["tick"]:
        return deepcopy(keys[-1]["value"])
    i = bisect_right([k["tick"] for k in keys], tick) - 1
    a, b = keys[i:i+2]
    w = (tick - a["tick"]) / (b["tick"] - a["tick"])
    if a["interp"] == "sine_inout":
        w = (1 - math.cos(math.pi * w)) / 2
    return mix(a["value"], b["value"], w)


def loop_clip(clip, count, *, close=False, ping_pong=False):
    source = validate_clip(clip)
    if isinstance(count, bool) or not isinstance(count, int) or not 1 <= count <= 1000:
        raise AnimationError("count必须为1..1000整数")
    if count == 1:
        return source
    duration = positive(source["duration"])
    edits = []
    for (actor, channel), keys in tracks(source).items():
        first, last = sample(keys, 0), sample(keys, duration)
        if first != last and not close and not ping_pong:
            raise AnimationError("循环首尾不相同；显式使用close或ping_pong")
        base = deepcopy(keys) + [{"actor": actor, "channel": channel, "tick": 0, "value": first, "interp": keys[0]["interp"]}, {"actor": actor, "channel": channel, "tick": duration, "value": first if close and not ping_pong else last, "interp": keys[-1]["interp"]}]
        base = make_clip(base, duration)["edits"]
        for repetition in range(count):
            reverse = ping_pong and repetition % 2 == 1
            for index, original in enumerate(base):
                e = deepcopy(original)
                e["tick"] = repetition * duration + (duration - e["tick"] if reverse else e["tick"])
                if reverse and index > 0:
                    e["interp"] = base[index - 1]["interp"]
                edits.append(e)
                if len(edits) > MAX_KEYS:
                    raise AnimationError("循环超过20000关键帧")
    return make_clip(edits, duration * count, source["tick_rate"], source["metadata"])


def grid(duration, step):
    if duration / step > MAX_KEYS:
        raise AnimationError("采样超过20000关键帧")
    return [min(i * step, duration) for i in range(math.ceil(duration / step) + 1)]


def blend_clips(first, second, weight=.5, sample_step=None):
    a, b = validate_clip(first), validate_clip(second)
    if a["tick_rate"] != b["tick_rate"]:
        raise AnimationError("混合前必须统一tick_rate")
    weight = number(weight)
    if not 0 <= weight <= 1:
        raise AnimationError("weight必须在0..1")
    duration = max(a["duration"], b["duration"])
    extra = grid(duration, positive(sample_step)) if sample_step is not None else []
    ta, tb = tracks(a), tracks(b)
    edits = []
    for actor, channel in sorted(ta.keys() | tb.keys()):
        ka, kb = ta.get((actor, channel)), tb.get((actor, channel))
        times = {0, duration, *extra, *(e["tick"] for e in (ka or []) + (kb or []))}
        for t in sorted(times):
            v = sample(kb, t) if ka is None else sample(ka, t) if kb is None else mix(sample(ka, t), sample(kb, t), weight)
            edits.append({"actor": actor, "channel": channel, "tick": t, "value": v})
            if len(edits) > MAX_KEYS:
                raise AnimationError("混合超过20000关键帧")
    return make_clip(edits, duration, a["tick_rate"], {"operation": "blend"})


def plan_motion(description, duration, start, rig):
    description = text(description, "description").lower()
    patterns = {"wave": r"\b(?:wave|waving)\b|挥手|招手", "walk": r"\b(?:walk|walking)\b|走路|行走", "idle": r"\b(?:idle|breathe|breathing)\b|待机|呼吸", "bow": r"\b(?:bow|bowing)\b|鞠躬", "jump": r"\b(?:jump|jumping)\b|跳跃|起跳"}
    intents = [name for name, pattern in patterns.items() if re.search(pattern, description)]
    if len(intents) != 1:
        raise AnimationError("请只描述一种基础模板：挥手、走路、待机、鞠躬、跳跃；复杂动作请由Codex编排关键帧")
    intent = intents[0]
    duration, start = positive(duration), number(start)
    if start < 0 or not isinstance(rig, dict) or not isinstance(rig.get("bones"), dict):
        raise AnimationError("start不可为负，rig必须显式提供bones映射")
    actor, bones = text(rig.get("actor"), "rig.actor"), rig["bones"]
    for slot, name in bones.items():
        text(slot, "slot"); text(name, "实际骨骼名")
    if len(set(bones.values())) != len(bones):
        raise AnimationError("多个槽位不可映射同一骨骼")
    side = "left" if "左" in description or re.search(r"\bleft\b", description) else "right"
    required = {"wave": [side + "_arm"], "walk": ["left_arm", "right_arm", "left_leg", "right_leg"], "idle": ["root"], "bow": ["body"], "jump": ["root"]}[intent]
    if any(k not in bones for k in required):
        raise AnimationError("缺少rig骨骼槽位: " + ", ".join(k for k in required if k not in bones))
    edits = []
    amplitude = positive(rig.get("amplitude", 1))

    def emit(slot, phase, rotate=(0, 0, 0), translate=(0, 0, 0)):
        if slot not in bones:
            return
        rest = rig.get("rest", {}).get(slot, {})
        value = {"translate": vec3(rest.get("translate", [0, 0, 0])), "rotate": vec3(rest.get("rotate", [0, 0, 0])), "scale": vec3(rest.get("scale", [1, 1, 1]))}
        signs = vec3(rig.get("rotation_signs", {}).get(slot, [1, 1, 1]))
        value["rotate"] = [a + b * s * amplitude for a, b, s in zip(value["rotate"], rotate, signs)]
        value["translate"] = [a + b * amplitude for a, b in zip(value["translate"], translate)]
        edits.append({"actor": actor, "channel": "pose.bones." + bones[slot], "tick": start + phase * duration, "value": value, "interp": "sine_inout"})

    if intent == "wave":
        for phase, raised, swing in [(0, 0, 0), (.18, 1, 0), (.3, 1, -1), (.42, 1, 1), (.54, 1, -1), (.66, 1, 1), (.78, 1, 0), (1, 0, 0)]:
            emit(side + "_arm", phase, (0, 18 * swing, (-1 if side == "left" else 1) * 130 * raised))
            emit(side + "_forearm", phase, (-30 * raised, 0, 0))
    elif intent == "walk":
        period = positive(rig.get("cycle_ticks", 20))
        for t in grid(duration, period / 4):
            s = math.sin(2 * math.pi * t / period)
            for slot, amount in [("left_leg", 30), ("right_leg", -30), ("left_arm", -22), ("right_arm", 22)]:
                emit(slot, t / duration, (amount * s, 0, 0))
            emit("root", t / duration, translate=(0, .8 * s * s, 0))
    elif intent == "idle":
        for phase in (0, .25, .5, .75, 1):
            emit("root", phase, translate=(0, .4 * math.sin(math.pi * phase)**2, 0))
            emit("head", phase, (2 * math.sin(2 * math.pi * phase), 0, 0))
    elif intent == "bow":
        for phase, amount in [(0, 0), (.25, 1), (.65, 1), (1, 0)]:
            emit("body", phase, (45 * amount, 0, 0)); emit("head", phase, (12 * amount, 0, 0))
    else:
        for phase, height, crouch in [(0, 0, 0), (.15, -2, 1), (.35, 12, 0), (.5, 16, 0), (.65, 12, 0), (.85, -2, 1), (1, 0, 0)]:
            emit("root", phase, translate=(0, height, 0))
            emit("left_leg", phase, (-25 * crouch, 0, 0)); emit("right_leg", phase, (-25 * crouch, 0, 0))
    return make_clip(edits, start + duration)["edits"]


def two_bone_ik(root, target, length_a, length_b, pole=(0, 0, 1), *, stretch=False):
    """Geometric solve only; a rig adapter must turn directions into local-axis rotations."""
    root, target, pole = vec3(root), vec3(target), vec3(pole)
    a, b = positive(length_a), positive(length_b)
    dot = lambda x, y: sum(i * j for i, j in zip(x, y))
    norm = lambda v: math.sqrt(dot(v, v))
    delta = [t - r for t, r in zip(target, root)]
    requested = norm(delta)
    direction = [v / requested for v in delta] if requested > 1e-12 else [1, 0, 0]
    if stretch and requested > a + b:
        factor = requested / (a + b); a *= factor; b *= factor
    distance = max(abs(a - b), min(a + b, requested))
    pd = [p - r for p, r in zip(pole, root)]
    perpendicular = [v - dot(pd, direction) * d for v, d in zip(pd, direction)]
    if norm(perpendicular) < 1e-10:
        basis = min(range(3), key=lambda i: abs(direction[i]))
        perpendicular = [(1 if i == basis else 0) - direction[basis] * direction[i] for i in range(3)]
    magnitude = norm(perpendicular)
    perpendicular = [v / magnitude for v in perpendicular]
    axial = (a*a - b*b + distance*distance) / (2 * distance) if distance > 1e-12 else 0
    height = math.sqrt(max(0, a*a - axial*axial))
    joint = [r + axial*d + height*p for r, d, p in zip(root, direction, perpendicular)]
    end = [r + distance*d for r, d in zip(root, direction)]
    cosine = max(-1, min(1, (a*a+b*b-distance*distance)/(2*a*b)))
    return {"root": root, "joint": joint, "end": end, "target": target, "lengths": [a, b], "reachable": abs(distance-requested)<1e-7, "bend_degrees": 180-math.degrees(math.acos(cosine))}
