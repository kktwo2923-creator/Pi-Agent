> **2Agent** — Ktwo 下游构建，基于 [Zhou-Shilin/Aether](https://github.com/Zhou-Shilin/Aether)（GPL-3.0）。

<p align="center">
  <img src="app/src/main/res/drawable-nodpi/aether_mark.png" width="128" height="128" alt="2Agent · Pi + FreeHand">
</p>

<h1 align="center">2Agent</h1>

[English](README.md) · [下载 2Agent](https://github.com/kktwo2923-creator/Pi-Agent/releases) · [构建记录](https://github.com/kktwo2923-creator/Pi-Agent/actions/workflows/build-pi-agent-apk.yml) · [反馈](https://github.com/kktwo2923-creator/Pi-Agent/issues)

**一段对话，两种内核。** 在模型下方切换 Pi / FreeHand，不用复制聊天记录或重新选择模型。两者共用 Alpine 的 `/workspace`，Pi 的 Termux 工作目录独立。

## 开始使用

1. 从本仓库 Releases 获取正式签名 APK；没有发布时可按[构建指南](docs/BUILD-2AGENT.md)自行构建。Actions 里带 `unsigned` 的文件不能直接安装。Android 8.0+、arm64-v8a，保留原包名 `com.baimoqilin.aether`。使用同一签名直接覆盖旧版 2Agent，无需卸载或清除数据。独立预览版 `top.ktwo.twoagent` 不会被此包覆盖。
2. 设置模型提供商，初始化 Alpine。FreeHand 随包提供，缺少 Python 3 时首次使用需联网安装。打开「双核与工作区」可调整循环、超时和工具输出上限。
3. 要求助手生成文件并提供工作区 Markdown 链接，例如 `[报告](/workspace/report.pdf)`。点聊天顶栏的文件夹，按文件名、路径或链接标题搜索，再点文件预览或导出。

## 会话文件

列表只在点击时整理已完成回复里的显式文件链接和图片链接，按新到旧去重，最多 100 项、100 万字符。它不遍历磁盘，也不保留旧版本。切换会话后重新取当前对话；同一工作区里的文件可被覆盖或删除。推荐使用绝对路径，文件名的空格、`#`、`?`、`%` 应百分号编码。`twoagent://workspace/` 与 `minis://workspace/` 仅解释为本应用的 `/workspace/`，不访问 Minis 数据，不执行其设置或动作链接。

## 工具范围

| 能力 | Pi | FreeHand |
|---|---|---|
| 模型、对话、选定技能指令 | 共享 | 共享 |
| Alpine 命令和文件 | 支持 | `bash`、`read`、`write`、`edit`、`ls`、`find`、`grep` |
| 扩展、子代理、MCP、Chrome、手机操作 | 依平台、安装和授权 | 不加载；Pi 的原选择保留 |

FreeHand 专用文件工具支持至多 1 MiB 的 UTF-8 文本；`edit` 要求唯一匹配，`grep` 按字面文本，`find` 按文件名 glob。它们不等同于 Pi 的完整参数集。终端并非独立的会话沙箱。

## 扩展与贡献

参阅[扩展接口](docs/AETHER_EXTENSIONS.md)、[构建和发行](docs/BUILD-2AGENT.md)、[数据与隐私](docs/PRIVACY.md)。欢迎提交问题和 PR，请附平台、版本、使用的内核和复现步骤。

## Credits & license

2Agent by Ktwo · Based on [Aether](https://github.com/Zhou-Shilin/Aether) © Shilin “BaimoQilin” Zhou. Thanks to the Pi, FreeHand, OpenMinis/ish-arm64 and Termux contributors.

[GPL-3.0](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md) · [FreeHand notices](shared/src/commonMain/composeResources/files/freehand/THIRD_PARTY_NOTICES.md)
