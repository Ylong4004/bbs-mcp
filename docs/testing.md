# 构建与测试

## 自动化

```powershell
.\gradlew.bat :mod:build
cd python
uv sync --locked --python 3.11
uv run pytest -q
```

Java 测试包括：直接读取模组 metadata 的版本范围回归、随机 token 隔离/重启稳定性、工程路径校验。Python 测试覆盖动作模板、镜像、循环、混合、变速、IK、非法值、传输鉴权与响应 ID，并启动真实官方 MCP SDK stdio 客户端完成握手和离线工具调用。

## BBS 原生集成检查

```powershell
.\gradlew.bat :mod:runClient -PselfTest
```

这个显式测试模式仅新建 `bbs_mcp_selftest/<UUID>` 工程，使用已安装 BBS 运行时验证原生插值、原子失败、undo/redo、手动编辑撤销冲突、压缩工程保存后重新读取。结果在 `mod/run/bbs-mcp-selftest.json`。

测试工程不自动删除，便于检查；不更改用户的现有工程。该测试不代表图像/渲染已验证。

## 完整游戏烟雾测试

在独立的 `mod/run/saves/bbs-mcp-test-world` 准备一个可进入的世界副本：

```powershell
.\gradlew.bat :mod:runClient -PtestWorld -PwithIRLights
.\python\.venv\Scripts\python.exe .\scripts\live_smoke.py --game-dir .\mod\run --output .\docs\evidence
```

`-PwithIRLights` 显式加入本机 IRLights、内嵌 irl-core、Iris、Sodium 及运行库。只用于开发渲染验证；发布 JAR 不打包这些模组。Sodium 输入使用英文文件名缓存副本，规避 Windows Java 启动参数文件的系统编码问题，用户原 JAR 不变。

`live_smoke.py` 创建唯一 Film，读取真实骨架，批量写挥手动作，核对角度到弧度、批量失败原子性、原生 IK 配置、IRLights 属性动画、摄像机与两帧真实纹理截图，最后保存并导出测试工程。结果与 PNG 存入 `docs/evidence`。

加入 `-PselfTest` 后，进入世界还会自动创建另一个唯一工程，验证 MCP 批次能够通过 **BBS 原生编辑器 undo/redo**，并在原生通道手动编辑后被 MCP 与保存结果读到。结果为 `mod/run/bbs-mcp-editor-selftest.json`。这是自动直接调用原生编辑接口的验证，人工操作验收仍可按下节复核。

`scripts/sdk_live_smoke.py` 验证完整 stdio→HTTP→BBS→PNG→MCP ImageContent 链路；`scripts/batch_benchmark.py` 验证单次20,000键、重复请求去重、撤销/重做与保存。基准耗时只代表该次本机测试。

## 人工验收

1. 打开烟雾测试 Film，找到右臂骨骼轨道，在 BBS 时间轴确认关键帧存在。
2. 手动修改/移动/删除一个键，再用 MCP 读取，确认得到手动修改后的值。
3. 手动改动后调用 MCP 撤销，确认它报告冲突并保留手动内容。
4. 对比相同工程 0 与 18 tick 截图，确认姿态不同且不含编辑器控件。
5. 保存退出再打开，确认骨骼、镜头和灯光轨道仍可编辑。

发布记录中的“已通过”应以实际生成的结果文件为准。不同光影包、BOBJ 模型、多人服务器、长时间批处理及复杂物理动作需要单独验收，不由简单测试推断。
