# 动作交换格式与扩展接口

```json
{
  "schema": "bbs-mcp.motion/v1",
  "tick_rate": 20,
  "duration": 40,
  "metadata": {"source": "adapter-name"},
  "edits": [
    {
      "actor": "source-actor-id",
      "channel": "pose.bones.right_arm",
      "tick": 0,
      "value": {"translate": [0, 0, 0], "rotate": [0, 0, -90], "scale": [1, 1, 1]},
      "interp": "sine_inout",
      "op": "set"
    }
  ]
}
```

这是已实现的中性格式，不代表已连接任何第三方服务。`bbs_import_motion` 把 source actor 通过 `actor_map` 绑定到工程中的实际稳定 ID，按 `start` 偏移后一次批量写入 BBS。最多 20,000 条键，时间必须覆盖全部键。导入要求 `tick_rate=20`。

扩展适配器应完成：

1. 读取来源骨架与绑定姿态，明确轴方向、长度单位、根运动和帧率。
2. 映射到 `bbs_bones` 返回的实际骨骼；不要按名称盲目套用。
3. 将时间转换为 tick，将旋转转换为模型局部偏移，将平移转换为该模型单位。
4. 用本模块 `validate_clip` 校验，调用 `bbs_import_motion`，再渲染若干关键姿态验收。

Kimodo、视频动捕、Blockbench 可各自实现 `source data → motion/v1` 转换器，复用批量提交、备份、原生时间轴和截图反馈。当前项目没有伪造这些服务的 API 或网络调用。

离线镜像/混合只接受可计算的 `linear/sine_inout`，Euler 旋转在混合时走最短角路径；原生 `r/q/t` 必须由适配器转换后再进行这些计算。BBS 原生批量接口仍可直接读写其完整曲线/四元数数据。
