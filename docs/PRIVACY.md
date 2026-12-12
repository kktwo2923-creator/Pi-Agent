# 2Agent · 数据与隐私 / Data and privacy

适用于本仓库构建的 2Agent。自定义构建、模型提供商和扩展可能有不同的数据处理方式。

- **对话与文件**：应用在设备上保存配置及会话。Pi 和 FreeHand 共用 Alpine `/workspace`；「会话文件」只索引当前对话中助手给出的文件链接，不是文件隔离或独立备份。删除会话不保证删除工作区中的文件。清理时也要检查导出副本、备份和外部运行环境。
- **模型与工具**：向所选服务发送请求时，提示词、相关对话、所选技能、附件内容和工具结果可能随请求发送。模型提供商的留存和处理规则由其决定。浏览、下载、扩展、MCP 和终端命令也可能连接其他服务。不要把不希望发送的内容放入会话或工具上下文。
- **设备访问**：可选的手机操作、浏览器、麦克风、文件选择器等功能依赖平台支持及相应授权。屏幕或网页内容可能成为模型输入。可在应用和系统设置中关闭相应功能、撤销授权。FreeHand 的专用文件工具只处理工作区文本，但 Alpine 终端本身不是按会话隔离的。
- **联网与诊断**：初始化运行环境、安装软件包、获取模型目录、检查更新或访问扩展时可能请求外部服务。构建系统支持可配置的 PostHog 分析；具体是否启用取决于构建配置和设置。报告问题前请从日志、截图和导出文件中移除个人信息及凭据。
- **反馈**：[项目 Issues](https://github.com/kktwo2923-creator/Pi-Agent/issues) 为公开页面，请勿提交敏感内容。

## English

This note applies to builds of this repository. Chats and configuration are stored on device. Both engines share the Alpine workspace. Chat files is a per-conversation index of assistant links, not isolated storage or a backup. Removing a chat does not necessarily remove the files, exports or external copies.

Requests to the chosen model provider may include prompts, relevant history, selected skills, attachments and tool output. Provider retention policies apply. Device and browser features can include screen or page data in requests, subject to platform permissions. Disable tools and revoke system access when not needed. Extensions, MCP servers, shell commands, package installation, catalog lookups and updates may contact other services. Analytics support depends on build configuration and settings. Redact personal data and secrets before submitting public issue reports.
