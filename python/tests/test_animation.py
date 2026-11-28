from copy import deepcopy
import math
import pytest
from bbs_mcp.animation import *


def edit(tick, value, channel="x"):
    return {"actor": "stable-actor", "channel": channel, "tick": tick, "value": value}


@pytest.fixture
def rig():
    return {"actor": "stable-actor", "bones": {k: "actual_" + k for k in ("root", "body", "head", "left_arm", "right_arm", "left_leg", "right_leg")}}


@pytest.mark.parametrize("description", ["挥手", "walk", "待机", "bow", "跳跃"])
def test_planner_rig_and_timing(description, rig):
    before = deepcopy(rig)
    keys = plan_motion(description, 40, 10, rig)
    assert min(k["tick"] for k in keys) == 10
    assert max(k["tick"] for k in keys) == 50
    assert all(k["channel"].removeprefix("pose.bones.") in rig["bones"].values() for k in keys)
    assert all(set(k["value"]) == {"translate", "rotate", "scale"} for k in keys)
    assert before == rig


@pytest.mark.parametrize("description", ["翻跟头", "walk and wave", "", "跳舞"])
def test_unsupported_description(description, rig):
    with pytest.raises(AnimationError):
        plan_motion(description, 20, 0, rig)


def test_missing_rig_and_left_hand(rig):
    del rig["bones"]["left_arm"]
    with pytest.raises(AnimationError, match="left_arm"):
        plan_motion("左手挥手", 20, 0, rig)


def test_wave_raises_outward_in_default_player_rig(rig):
    right = plan_motion("右手挥手", 60, 0, rig)
    assert max(k["value"]["rotate"][2] for k in right) == 130
    left = plan_motion("左手挥手", 60, 0, rig)
    assert min(k["value"]["rotate"][2] for k in left) == -130


def test_mirror_involution():
    clip = make_clip([edit(0, {"translate": [1, 2, 3], "rotate": [10, 20, 30], "scale": [1, 1, 1]}, "pose.bones.arm.L")])
    mirrored = mirror_clip(clip, {"arm.L": "arm.R"})
    assert mirrored["edits"][0]["value"]["rotate"] == [10, -20, -30]
    assert mirror_clip(mirrored, {"arm.L": "arm.R"}) == clip


def test_loop_seams_and_retime():
    source = make_clip([edit(0, 0), edit(5, 1), edit(10, 0)])
    loop = loop_clip(source, 3)
    assert [k["tick"] for k in loop["edits"]] == [0, 5, 10, 15, 20, 25, 30]
    assert retime_clip(loop, 2)["duration"] == 60
    bad = make_clip([edit(0, 0), edit(10, 1)])
    with pytest.raises(AnimationError): loop_clip(bad, 2)
    assert loop_clip(bad, 2, close=True)["edits"][-1]["value"] == 0
    assert [k["value"] for k in loop_clip(bad, 2, ping_pong=True)["edits"]] == [0, 1, 0]


def test_loop_preserves_source_interpolation():
    source = make_clip([dict(edit(0, 0), interp="sine_inout"), edit(5, 1), edit(10, 0)])
    assert loop_clip(source, 2)["edits"][0]["interp"] == "sine_inout"


def test_blend_samples_curve_and_angles():
    a = make_clip([edit(0, 0), edit(10, 10)])
    b = make_clip([edit(0, 10), edit(5, 20), edit(10, 30)])
    assert [k["value"] for k in blend_clips(a, b)["edits"]] == [5, 12.5, 20]
    a = make_clip([edit(0, {"rotate": [0, 170, 0]})])
    b = make_clip([edit(0, {"rotate": [0, -170, 0]})])
    assert blend_clips(a, b)["edits"][0]["value"]["rotate"][1] == 180


@pytest.mark.parametrize("value", [float("nan"), float("inf"), None, object()])
def test_invalid_values(value):
    with pytest.raises(AnimationError): make_clip([edit(0, value)])


def test_actor_binding_preserves_input():
    clip = make_clip([edit(0, 0), edit(10, 1)])
    bound = clip_to_edits(clip, 7, {"stable-actor": "other-stable-id"})
    assert bound[0]["actor"] == "other-stable-id"
    assert bound[-1]["tick"] == 17 and clip["edits"][-1]["tick"] == 10


@pytest.mark.parametrize("target,a,b,pole,stretch", [([2, 0, 0], 2, 2, [0, 0, 1], False), ([10, 0, 0], 2, 3, [0, 0, 1], False), ([10, 0, 0], 2, 3, [0, 0, 1], True), ([0, 0, 0], 2, 2, [0, 0, 0], False), ([0, 0, 0], 3, 1, [0, 0, 0], False)])
def test_ik_preserves_segment_lengths(target, a, b, pole, stretch):
    result = two_bone_ik([0, 0, 0], target, a, b, pole, stretch=stretch)
    assert math.dist(result["root"], result["joint"]) == pytest.approx(result["lengths"][0])
    assert math.dist(result["joint"], result["end"]) == pytest.approx(result["lengths"][1])
    assert all(math.isfinite(v) for v in result["joint"])
