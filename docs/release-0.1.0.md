# 0.1.0 验证记录

验证日期：2026-11-28。作者：歪浪Ylong。

| 验证项目 | 结果 |
| --- | --- |
| Java 21 编译、生产 JAR remap、3 项 Java 回归测试 | 通过 |
| 官方 Python MCP SDK、30 项 Python 测试、wheel/sdist 构建 | 通过 |
| BBS 原生关键帧插值、批量失败原子性、MCP 撤销/重做、手动冲突、压缩保存重读 | 通过 |
| BBS 原生编辑器撤销/重做 MCP 批次、原生手动通道编辑可被 MCP 与保存读取 | 通过 |
| 原生模型骨架读取、挥手 K 帧、度/弧度转换、原生 IK 配置、IRLights 参数 K 帧 | 通过 |
| 同工程 0 / 18 tick 实际导出纹理截图，视觉检查并修正挥手方向 | 通过 |
| 真实 MCP stdio 客户端获取 PNG ImageContent，21 个工具注册 | 通过 |
| 一次 20,000 个关键帧、请求去重、撤销/重做及保存 | 通过；本次批量提交约 0.68 秒 |

测试环境采用 Minecraft 1.21.11、Fabric Loader 0.20.1、BBS 2.7-1.21.11、IRLights 1.1.8、Iris 1.10.8、Sodium 0.8.15-beta.2。渲染测试使用独立游戏目录及世界副本，新增唯一测试 Film。

机器可读证据和图像在 [evidence/](evidence/)：

- [原生数据测试](evidence/native-selftest.json)
- [原生编辑器测试](evidence/native-editor-selftest.json)
- [实际场景烟雾测试](evidence/live-smoke.json)
- [MCP 图像返回测试](evidence/mcp-stdio-live.json)
- [20,000 键基准](evidence/batch-benchmark.json)
- [0 tick PNG](evidence/frame-0.png)、[18 tick PNG](evidence/frame-18.png)
- [构建产物 SHA-256](evidence/build.json)

尚未据此声称验证：任意第三方骨架、BOBJ 的所有约束组合、不同光影包的灯光视觉结果、长片动画物理稳定性、远程服务器工程、Kimodo/动捕/Blockbench 实时连接。模板、镜像、动作混合及中性格式的具体边界见 README。
