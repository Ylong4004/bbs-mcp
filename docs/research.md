# BBS FS 2.7 源码研究与适配边界

## 研究基线

用户参考库的默认 README 仍提到旧版本；本项目实际检出 [1.21.11 分支](https://github.com/Wemppy4/bbs-fs/tree/1.21.11)，固定研究提交：`9fb7f936ad563b6299fba84ab2dbd211b4776543`。关键 Java 签名另外用 `javap` 对本机 `bbs-2.7-1.21.11.jar` 核对，编译和运行都使用这个已安装 JAR。

Python 服务使用 [官方 MCP Python SDK](https://github.com/modelcontextprotocol/python-sdk)。实际依赖版本和哈希由 `python/uv.lock` 固定。

## Addon API 2

[ADDONS.md](https://github.com/Wemppy4/bbs-fs/blob/9fb7f936ad563b6299fba84ab2dbd211b4776543/ADDONS.md) 明确以 `mchorse.bbs_mod.api` 为稳定契约，`BBSApi.VERSION` 当前为 2。扩展入口调用 `BBSApi.requireVersion("bbs_mcp", 2)`。本扩展不注册新的 Form/Clip，所以使用独立 Fabric client 入口，在 `CLIENT_STARTED` 后启动服务；不需要 Mixin。

工程管理、原生编辑器和截图纹理仍涉及 BBS 内部类。这些调用集中在 `BbsService` 和 `RenderService`，不能宣称只依赖稳定 API。升级 BBS 应重新编译并运行集成测试。目标版本范围是 `>=2.7-0 <2.8-0`，其中 `-0` 用于接受 Fabric 语义版本中的 `2.7-1.21.11` 后缀。

## 工程与文件

`Film` 是 `ValueGroup`，包含摄像机 `Clips`、角色 `Replays`、分类、标记与元数据。一个 Film 对应本项目所说的工程/场景，没有凭空引入第二套场景结构。

- [FilmManager](https://github.com/Wemppy4/bbs-fs/blob/9fb7f936ad563b6299fba84ab2dbd211b4776543/src/main/java/mchorse/bbs_mod/film/FilmManager.java) 使用 `.dat` 和 `CompressedDataStorage`。
- 压缩层是 `DataGzipStorage`；解压后的 `DataStorage` 有 `BBS1` 魔数和 BBS 自己的类型编码。`.dat` 不是普通 JSON 或 NBT。
- `SaveVersion.KEY` 是 `bbs_version`，当前格式为 2；管理器加载时进行迁移，并拒绝较新格式。
- 单人世界的 Film 文件由 BBS 的世界管理器管理，通常位于 `saves/<world>/bbs/films`；主菜单的本地 Film 库位于 `config/bbs/data/films`。远程工程由不同 Repository 管理，本版本明确不接管。
- 导出用 BBS `toData` 转为 JSON；导入交给 BBS `fromData`，保留原生可编辑结构。备份使用独立 JSON 文件，避免自制压缩编码器。

## 稳定标识

`Replays` 是 `ValueStableList<Replay>`；角色 ID 不能替换成列表下标。BodyPart 也使用稳定 ID，Form 路径以 `/` 分隔。迁移代码会修复旧工程中的序号引用。接口要求先读到实际 ID，再构造编辑请求。

`Replay` 包含 `form`、移动 `keyframes`、属性 `properties`、动作 `actions` 和循环等参数。角色、模型、材质、灯光都是 Form 树中的值，不必创建与 BBS 脱离的 AI 数据副本。

## 原生时间轴

[TrackId](https://github.com/Wemppy4/bbs-fs/blob/9fb7f936ad563b6299fba84ab2dbd211b4776543/src/main/java/mchorse/bbs_mod/film/replays/tracks/TrackId.java) 是轨道地址解析的唯一来源。典型地址：

| 类型 | 根 Form 地址例子 |
| --- | --- |
| 角色移动 | `x`、`y`、`z`、`yaw` 等 ReplayKeyframes 通道 |
| 单骨骼姿态 | `pose.bones.right_arm` |
| 普通 Form 属性 | `intensity`、`color`、`model` 等实际路径 |
| IK / 极向目标 | `ik_targets/<tip>`、`pole_targets/<tip>` |
| IK 数值控制 | `ik` |
| 材质属性 | `materials.<material>.lighting` 等 |

BodyPart 的稳定 Form 路径放在以上地址之前。

`FormProperties.tracks` 是 `Map<TrackId, KeyframeChannel>`，序列化为包含 kind/id/channel 的 tracks 列表。轨道工厂决定 value 的类型。每个 `KeyframeChannel` 保存 `type`、`keyframes` 和可选 `loops`；每个关键帧包含 `tick`、`value`、可选 `interp`、控制柄等。

`PoseTransform` 的原生 JSON 使用 `t/s/r/q`，其中 `r` 是弧度。立方模型骨骼的运行时通道可使用度，BOBJ 可使用弧度，但 `Pose` 层统一经 BBS 自己的转换。友好 `rotate` 接口在桥接边界转换为弧度，避免直接写运行时模型骨骼字段导致无法保存或时间轴不可见。

`KeyframeChannel.insert` 会查找和排序；批量接口先按原生轨道汇总进 TreeMap，完成整个批次后一次 `fromData`，保留循环与关键帧附加信息。BBS 原生插值器负责后续求值。循环使用原生 `KeyframeLoop`；离线动作变换则生成普通可编辑关键帧。

## FK / IK

FK 写原生骨骼轨道。`BoneTrack` 会把关键帧姿态叠加到 Form 的基础 Pose；因此轨道值不等于动画/IK/物理后的最终骨骼世界矩阵。

IK 结构位于 `ModelForm.bones` 的 `FormBone`，包括 `ik_target`、`ik_pole_target`、`ik_chain_length`、伸展开关和 `IKControl`。本项目直接编辑这些结构。目标骨骼必须存在于模型中；跨角色的动态绑定用目标轨道的原生 `Anchor`。

重要：目标轨道工厂是 `KeyframeFactories.ANCHOR`，不是 xyz/Vector4。Anchor 指向角色稳定 ID 和 attachment 路径，附带变换和继承开关。纯 Python 两骨骼求解器只返回关节位置，不能未经绑定轴转换就当作 Euler 旋转写给任意骨架。

## IRLights 1.1.8

本机 `irlite-1.1.8+mc1.21.11.jar` 的元数据和字节码显示：

- Form ID 为 `irlite:point_light` 和 `irlite:spotlight`。
- 公共属性包括 `color`、`intensity`、`beam_strength` 等；点光有 `radius`；聚光有 `range`、`radius`、`inner_radius`、cookie 参数。应以 `properties.list` 的实际返回为准。
- Addon 使用 BBS 的普通值/关键帧工厂，桥接不需要编译依赖 IRLights 的 Java 类，也不需要 Mixin。
- JAR 内嵌 `irl-core-1.1.7.jar`；正常 Fabric 安装会加载，Loom 开发环境必须显式放入运行类路径。
- 实际灯光运行路径使用 Iris 类，开发渲染测试需提供 Iris、Sodium 及其运行库。仅加入 IRLights 后在无 Iris 环境进入世界会触发缺类，不能据此要求用户改动本来完整的安装。

## 线程、事务与截图

HTTP 只绑定 `127.0.0.1`，使用每个游戏目录独立生成的随机 token，拒绝浏览器 Origin。HTTP 线程只处理协议，所有 BBS/Minecraft 访问调度到客户端线程。超时后仍在队列的请求会取消，避免稍后偷偷落入编辑。

批量在原生 Film 副本上完成验证，写盘备份成功后再提交。通过 BBS Value 通知和编辑器刷新更新时间轴，并同步角色子树。MCP 历史按工程与库路径隔离；撤销比较内容指纹，忽略被动计时元数据，检测到手动编辑时保留手动内容并报冲突。

[UIFilmPreview](https://github.com/Wemppy4/bbs-fs/blob/9fb7f936ad563b6299fba84ab2dbd211b4776543/src/client/java/mchorse/bbs_mod/ui/film/UIFilmPreview.java) 的原生截图路径使用 `BBSRendering.scheduleAfterNextExportFrame` 和 `getTexture`。本项目沿用这一真实导出纹理路径，等待两个导出帧完成，校验工程/revision/游标后读取 OpenGL 纹理并转 PNG。像素打包状态用 BBS `PixelPackState` 保存恢复，并恢复纹理绑定。截图不是桌面截图，也不会包含编辑器控件。

同时只允许一个截图任务，截图期间拒绝其他工程操作；用户手动改动时返回 `capture_conflict`。图像和元数据返回同一结果，允许 Codex 检查并继续修正。
