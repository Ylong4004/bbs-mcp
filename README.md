# BBS MCP

通过 MCP 直接操控 BBS FS 的 Minecraft 动画制作工具，支持 AI 辅助动作设计、批量关键帧编辑、骨骼控制与渲染反馈。

BBS MCP 由独立 Fabric 客户端扩展模组和 Python MCP Server 组成。扩展直接调用 BBS 内部接口，无需修改 BBS 本体或模拟鼠标、键盘。生成的动画保留为 BBS 原生时间轴数据，可继续在编辑器中手动调整。

## 功能

- **工程读取**：查询工程、场景角色、模型资源、骨骼层级、基础姿态、可动画属性及时间轴。
- **关键帧编辑**：创建、修改、删除关键帧，单次原子批量操作最多支持 20,000 条关键帧，支持多角色、跨轨道编辑、插值与贝塞尔控制柄。
- **骨骼控制**：支持 FK 位移、旋转、缩放，原生 IK 链配置，以及 IK 目标和极向目标的 Anchor 关键帧。
- **动作制作**：提供挥手、走路、待机、鞠躬、跳跃模板，以及镜像、循环、变速、采样混合和两骨骼几何 IK。
- **场景与镜头**：编辑角色站位和摄像机关键帧，编排多人动画。
- **灯光控制**：创建 IRLights Form，查询和修改灯光属性，通过原生属性轨道制作灯光动画。
- **渲染反馈**：获取指定时间点的 PNG 截图，通过 MCP 返回图像，供支持视觉的客户端检查并迭代修改。
- **工程管理**：保存原生 `.dat` 工程、自动备份、32 步 MCP 撤销与重做，以及原生 JSON 导入导出。
- **扩展接口**：提供 `bbs-mcp.motion/v1` 动作交换格式，为 Kimodo、视频动作捕捉和 Blockbench 适配器预留入口。

## 环境要求

| 组件 | 目标版本 | 用途 |
| --- | --- | --- |
| Minecraft Java Edition | 1.21.11 | 游戏客户端 |
| Java | 21 | 运行游戏；源码构建需要 JDK 21 |
| Fabric Loader | 0.20.1 | 模组加载器 |
| Fabric API | 0.141.6+1.21.11 | Fabric 运行依赖 |
| BBS FS | 2.7-1.21.11，Addon API 2 | 动画编辑器 |
| Python | 3.11+ | MCP Server |
| uv | 支持项目锁文件的版本 | Python 依赖管理与运行 |
| IRLights | 1.1.8+mc1.21.11，可选 | 灯光功能 |

Python 依赖版本见 [uv.lock](python/uv.lock)。源码构建使用仓库自带的 Gradle Wrapper，无需单独安装 Gradle。

使用 IRLights 时，还需按该模组要求安装其依赖并配置光影环境。普通工程与骨骼编辑无需安装 IRLights。

## 安装

以下命令以 Windows PowerShell 为例。`C:\path\to\bbs-mcp` 表示仓库目录，`C:\path\to\minecraft-instance` 表示实际游戏实例目录，使用前请替换。这些路径均为占位示例。

游戏实例目录应包含实际加载的 `mods` 和 `config` 文件夹；使用启动器的版本隔离功能时，应选择对应实例目录。

### 1. 安装 Fabric 扩展

先按[源码构建](#源码构建)生成模组，再将以下文件复制到游戏实例的 `mods` 文件夹：

```text
mod/build/libs/bbs-mcp-0.1.0.jar
```

也可以在仓库根目录运行安装脚本：

```powershell
.\scripts\install.ps1 -GameDir 'C:\path\to\minecraft-instance' -SkipBuild
```

安装脚本会复制模组、文档及 Python 服务源码。省略 `-SkipBuild` 时，会先执行构建。

启动游戏后，模组会自动生成 `config/bbs-mcp.json`，其中包含本地通信端口和随机访问令牌。Python 服务会从指定游戏目录读取配置，无需手动复制令牌。默认桥接地址为 `http://127.0.0.1:18771/api`。

### 2. 安装 Python 服务依赖

在仓库根目录执行：

```powershell
cd python
uv sync --locked --python 3.11
```

该命令在 `python/.venv` 中创建虚拟环境并安装依赖。

### 3. 配置 MCP 客户端

将以下配置加入 Codex 的 MCP 配置，并替换仓库路径与游戏实例路径：

```toml
[mcp_servers.bbs_mcp]
command = 'C:\path\to\bbs-mcp\python\.venv\Scripts\python.exe'
args = ['-m', 'bbs_mcp.server', '--game-dir', 'C:\path\to\minecraft-instance']
startup_timeout_sec = 20
tool_timeout_sec = 60

[mcp_servers.bbs_mcp.env]
PYTHONUTF8 = '1'
```

macOS 或 Linux 下，将 `command` 改为对应虚拟环境中的 `python/.venv/bin/python` 绝对路径。

配置示例：

| 文件 | 使用场景 |
| --- | --- |
| [codex.toml](examples/codex.toml) | Codex 使用仓库中的 Python 虚拟环境 |
| [mcp.json](examples/mcp.json) | 使用 `mcpServers` 格式的 stdio MCP 客户端 |
| [codex-installed.toml](examples/codex-installed.toml) | 通过 uv 运行安装脚本复制到游戏目录中的服务 |

客户端通过 **stdio** 启动 Python MCP Server，再由 Python 服务连接游戏内扩展。`18771/api` 是内部桥接接口，不能填入客户端的 MCP Streamable HTTP 地址。

### 4. 验证连接

1. 启动安装了 BBS FS 和 BBS MCP 的游戏实例，进入单人世界。
2. 在 MCP 客户端调用 `bbs_status` 检查连接，再调用 `bbs_projects` 查询工程。
3. 使用 `bbs_project` 的 `read` 操作读取工程，取得角色 ID；通过 `bbs_bones` 查询骨骼名称。
4. 使用 `bbs_pose` 或 `bbs_keyframes` 编辑动作，调用 `bbs_capture` 获取截图。
5. 使用 `bbs_project` 的 `save` 操作保存，并在 BBS 时间轴中检查结果。

## 使用示例

可以向支持图像输入的 Codex 客户端描述目标动作：

> 读取当前 BBS 工程，检查主角骨骼。让主角在 3 秒内抬起右手挥两下再放下，保留原角色站位。批量 K 帧后，在准备、最高点和结束姿态截图检查，修正后保存工程。

基础动作可以先通过 `bbs_animate` 的 `apply=false` 预览生成数据，再写入时间轴。复杂表演由客户端结合工程、骨骼信息和截图编排批量关键帧。

完整参数与调用示例见[工具接口文档](docs/tools.md)。

## 数据约定

- **时间单位**：使用 tick，20 tick 为 1 秒，允许小数。视频导出帧率独立于时间轴单位，例如 60 FPS 下，时间索引 30 对应 10 tick。
- **位置单位**：角色移动轨道 `x/y/z` 使用 Minecraft 方块；骨骼 `translate` 使用模型本地单位。立方体模型通常为 16 像素对应 1 方块，其他模型应遵循自身比例。
- **旋转单位**：友好格式的 `rotate` 使用度；原生格式的 `r` 使用弧度。原生四元数 `q` 通过原生格式读写。
- **骨骼姿态**：骨骼轨道表示叠加在模型基础姿态和动画上的偏移。`bbs_sample` 返回轨道采样值，最终 IK 与物理效果需结合渲染截图检查。
- **编辑一致性**：读取工程时优先使用 BBS 中已打开的同名对象，以保留未保存修改。批量编辑先验证副本，再备份并提交；可通过 `expected_revision` 检查并发修改。
- **保存与撤销**：编辑和显式保存分开执行，BBS 自身的自动保存仍按其配置运行。MCP 撤销检测到后续冲突时会拒绝覆盖；切换世界会隔离缓存与撤销记录。

运行数据相对于游戏实例目录存放：

| 路径 | 内容 |
| --- | --- |
| `config/bbs-mcp.json` | 通信配置与访问令牌 |
| `config/bbs-mcp/backups/` | 编辑前的工程备份 |
| `config/bbs-mcp/renders/` | 渲染截图 |

## 当前限制

- 支持单人世界与本地工程，暂不支持远程服务器工程编辑。
- 内置自然语言动作入口采用基础模板规划；复杂动作需要客户端继续编排和调整关键帧。
- 动作镜像要求左右骨骼具有相同的局部坐标基；动作混合支持友好格式的欧拉角变换及 `linear`、`sine_inout` 插值。复杂原生曲线与四元数需要适配器处理。
- 动作交换格式要求导入方转换骨架、坐标系和单位；尚未提供 Kimodo、视频动捕服务或 Blockbench 实时 MCP 连接器。
- 截图需要正在运行的游戏图形环境与世界。截图操作会打开 BBS 编辑器、暂停播放、切换到工程摄像机，并停留在指定时间点。
- 穿模、构图和动作质量由支持视觉的 MCP 客户端检查，服务本身不包含自动碰撞检测器或视觉模型。

## 源码构建

准备 JDK 21、uv，以及已安装目标版本 BBS FS 的游戏实例。确保 `JAVA_HOME` 指向 JDK 21，在仓库根目录执行：

```powershell
.\scripts\build.ps1 -GameDir 'C:\path\to\minecraft-instance'
```

脚本会构建 Fabric 扩展、安装 Python 依赖、运行 Python 测试并构建 Python 分发包。主要产物为：

```text
mod/build/libs/bbs-mcp-0.1.0.jar
python/dist/
```

也可以分别构建与测试：

```powershell
.\gradlew.bat :mod:build '-PgameDir=C:\path\to\minecraft-instance'
cd python
uv sync --locked --python 3.11
uv run pytest -q
uv build
```

构建直接引用游戏实例中的 BBS JAR，无需重新构建或替换 BBS 本体。更多验证方法见[测试说明](docs/testing.md)。

## 文档

| 文档 | 内容 |
| --- | --- |
| [工具接口](docs/tools.md) | MCP 工具、参数与调用方式 |
| [源码研究](docs/research.md) | BBS FS、Addon API 与数据结构分析 |
| [测试说明](docs/testing.md) | 构建、自动化测试与游戏内验证 |
| [动作交换格式](docs/motion-format.md) | 外部动作数据与适配器接口 |

## 相关项目

- [BBS FS](https://github.com/Wemppy4/bbs-fs)：本项目对接的 Minecraft 动画编辑器。
- [MCP Python SDK](https://github.com/modelcontextprotocol/python-sdk)：Python MCP Server 使用的官方 SDK。

## 许可证

本项目使用 [MIT License](LICENSE)。第三方项目及依赖的相关说明见 [NOTICE](NOTICE)。

作者：**歪浪Ylong**
