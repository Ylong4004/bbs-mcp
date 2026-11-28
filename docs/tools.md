# MCP 工具接口

服务使用 stdio，工具参数由官方 MCP SDK 自动生成 JSON Schema。下表中的 `film` 是工程相对 ID，`actor` 是 `project.read.data.replays[].id` 返回的稳定 ID。

## 工具清单

| MCP 工具 | 作用 / 主要参数 |
| --- | --- |
| `bbs_status()` | BBS/Addon API/世界/IRLights 状态 |
| `bbs_projects()` | 当前工程库路径和 Film 列表 |
| `bbs_project(action,film,data?)` | read/create/open/save/backup/export/import/undo/redo |
| `bbs_actor(action,film,actor?,label?,model?,position?,form?)` | 创建/删除角色；默认模型 player/steve |
| `bbs_models()` | 可用模型资源 |
| `bbs_bones(film,actor,form_path="")` | 实际骨架、父子关系、静止位置及基础 Pose |
| `bbs_properties(film,actor,values?)` | 列出实际 Form 属性，或批量设置静态属性 |
| `bbs_timeline(film,actor)` | 移动和属性轨道完整数据及插值类型 |
| `bbs_keyframes(film,edits,expected_revision?,request_id?)` | 最多 20,000 条原子批量关键帧编辑 |
| `bbs_pose(film,actor,frame,bones,form_path?,interpolation?)` | 一次给多个 FK 骨骼 K 帧 |
| `bbs_sample(film,frame,channels)` | BBS 原生轨道求值；不是最终世界矩阵 |
| `bbs_seek(film,frame)` | 打开原生编辑器并暂停定位 |
| `bbs_camera(film,edits,duration=100,clip=-1,layer=8)` | 原生摄像机 KeyframeClip；clip=-1 新建 |
| `bbs_capture(film,frame,width=1280,height=720)` | 文本元数据 + MCP PNG ImageContent |
| `bbs_animate(description,duration,rig,start=0,film?,apply=false)` | 基础中文/英文动作模板；默认只返回片段 |
| `bbs_motion_transform(operation,clip,options?,second?)` | mirror/loop/retime/blend/validate 离线动作计算 |
| `bbs_import_motion(film,clip,start=0,actor_map?)` | 中性 motion/v1 批量导入 |
| `bbs_ik_solve(root,target,length_a,length_b,pole?,stretch=false)` | 纯几何两骨骼求解 |
| `bbs_ik_configure(film,actor,tip,target,pole?,chain_length?,weight?,enabled?,stretch?,form_path?)` | 原生 ModelForm IK 链结构配置 |
| `bbs_ik_target(film,actor,controller,frame,target_actor,attachment?,pole?,form_path?)` | 原生 IK/极向目标 Anchor 关键帧 |
| `bbs_native_loop(film,channels,start,source_end,end,loop_id?)` | 原生有限循环块 |

还有 `animate_scene(description)` MCP prompt，指导先读取、再批量设计、渲染检查、迭代和保存。

## 批量 K 帧

```json
{
  "film": "demo/shot01",
  "expected_revision": "从read得到的revision",
  "request_id": "wave-take-001",
  "edits": [
    {"actor": "稳定ID", "channel": "x", "tick": 0, "value": 100},
    {"actor": "稳定ID", "channel": "x", "tick": 20, "value": 104, "interp": "sine_inout"},
    {
      "actor": "稳定ID",
      "channel": "pose.bones.right_arm",
      "tick": 10,
      "value": {"translate": [0,0,0], "rotate": [0,0,-110], "scale": [1,1,1]},
      "interp": "sine_inout"
    },
    {"actor": "稳定ID", "channel": "pose.bones.head", "tick": 30, "op": "delete"}
  ]
}
```

同 tick 的 set 覆盖已有值；未给 `interp`/控制柄时保留被覆盖键的附加信息。删除不存在的键是空操作，删除不存在的轨道会报错。原生循环的重复部分通过 BBS `getSourceTick` 映射到源键。

友好骨骼 value 接受 `translate/rotate/scale`，省略部分使用单位变换；这些是完整关键帧值，不是对旧值的局部字段补丁。原生值使用 `t/r/s/q`，必须遵守 BBS 原生单位。空对象 `{}` 是单位姿态；`null`、NaN、Infinity 拒绝。

插值从 `bbs_timeline.interpolations` 查询，包含 BBS 该版本实际注册的类型。贝塞尔控制柄可用 `handles:{lx,ly,rx,ry}`。控制柄单位沿用原生通道；复合姿态轨道应遵循 BBS 曲线语义。

返回包含 `film/revision/changed/backup/undo_depth`。同一工程中，相同 `request_id` 和完全相同请求会返回缓存结果；相同 ID 配不同参数会拒绝。缓存为进程内最近 256 个结果，重启后不保留。不要依赖自动重试来实现无限期去重。

## 摄像机

```json
{
  "film": "demo/shot01",
  "duration": 81,
  "clip": -1,
  "edits": [
    {"channel":"x","tick":0,"value":4},
    {"channel":"y","tick":0,"value":66},
    {"channel":"z","tick":0,"value":6},
    {"channel":"yaw","tick":0,"value":-33.69},
    {"channel":"pitch","tick":0,"value":7.9},
    {"channel":"fov","tick":0,"value":36},
    {"channel":"x","tick":80,"value":-4,"interp":"sine_inout"}
  ]
}
```

摄像机角度为 BBS Angle 的度，不是直接照搬玩家 yaw（BBS 相机与玩家方向有 180° 约定）。从相机位置到目标的差向量 `(dx,dy,dz)` 可用 `yaw=atan2(dz,dx)*180/pi+90`、`pitch=-atan2(dy,hypot(dx,dz))*180/pi`。摄像机键使用 Clip 内部局部 tick。

## 灯光

`bbs_actor(create)` 可传原生 Form：

```json
{"film":"demo/shot01","label":"Key Light","position":[2,66,2],"form":{"id":"irlite:point_light","intensity":2,"radius":8}}
```

读取新角色稳定 ID 后，`bbs_properties` 查询该光源的真实属性，`bbs_keyframes` 给 `intensity/radius/color` 等通道 K 帧。聚光 ID 是 `irlite:spotlight`。颜色的原生格式应从实际查询结果取得；不要猜测颜色对象结构或数值范围。形变/旋转和位置同样通过原生 Form 属性或角色移动轨道控制。

## IK

`bbs_ik_configure` 配置 tip 到目标控制骨骼的链，目标和 pole 必须存在于模型，`target=""` 清除链。任意模型都需要正确的父子关系和专用控制骨骼。

跨角色目标用 `bbs_ik_target`：`target_actor` 必须是同一 Film 的稳定 ID，`attachment` 是目标骨骼/BodyPart 的路径。目标轨道的原生值是 Anchor：

```json
{"actor":"目标角色稳定ID","attachment":"right_arm","inheritPosition":true,"inheritRotation":true,"inheritScale":true}
```

原生 IK 数值轨道可经批量接口编辑，channel 为 `ik`，其 value 为 `{"ik":{"tip骨骼":{"weight":0.5,"softness":0.05,"pole_angle":0,"enabled":true,"pole":true}}}`。具体链结构不随每个数值关键帧重复存储。

## 截图与复核

`bbs_capture` 返回两个 MCP 内容块：元数据 JSON 和 PNG 图像。元数据包含工程、tick、revision、像素尺寸、文件路径。尺寸范围 64..4096，最多 8,388,608 像素；奇数尺寸向上取偶数。需先进入单人世界，工程中必须有摄像机。

操作会暂停并定位、关闭飞行视角、采用工程相机；等待两个真实导出帧并校验状态后截图。截图完成/异常时恢复原预览尺寸。BBS 正在导出视频时拒绝截图。用户在等待期间手动移动游标或修改内容会得到 `capture_conflict`，图像不会被冒充为原状态。

服务不对截图进行自动穿模判定；Codex 可读取图像后重新批量编辑与截图。

## 内部 HTTP 桥接协议

仅供 Python 服务/调试客户端使用：`POST http://127.0.0.1:18771/api`，`Authorization: Bearer <config token>`，`Content-Type: application/json`。请求上限 8MiB；不允许浏览器 Origin。

```json
{"id":"request-uuid","method":"keyframes.batch","params":{"film":"demo","edits":[]}}
```

成功：`{"id":"...","result":{...}}`；失败：`{"id":"...","error":{"code":"invalid_params|operation_failed|timeout|unauthorized","message":"..."}}`。参数错误/业务错误返回带 error 的 JSON；鉴权失败使用 HTTP 401、过大 413、线程超时 504。`GET /health` 只返回服务名与版本，不返回 token/工程。

原生方法映射见 `bbs_status.methods`。HTTP method 和 MCP tool name 不同，例如 `bbs_capture → render.capture`。

## 保存、撤销和外部变化

修改不会隐式执行 `project.save`；应明确保存，BBS 原生周期保存仍受用户配置控制。MCP 每次提交前写备份，保存时还会经过 BBS 自带的 `.dat` 备份逻辑。

MCP 撤销栈为每工程最多 32 步、仅当前进程有效。撤销只针对最近的 MCP 操作，校验修改后指纹；检测到手动/外部改动时返回 `undo_conflict`。工程主动编辑计时不参与内容指纹。BBS 原生 Value 通知也会收到编辑；原生手动历史的具体合并/显示由 BBS 管理。
