<div align="center">
  <img src="docs/icon.png" alt="Miorahub" width="96" />
  <h1>Miorahub</h1>
  <p>原生 Android 大模型与 Agent 客户端</p>
  <p>
    <a href="README.md">English</a> · <strong>简体中文</strong> · <a href="README_ZH_TW.md">繁體中文</a>
  </p>
  <p>
    <a href="https://github.com/Mitasul/Miorahub/releases">下载安装包 (Releases)</a> · <a href="https://discord.gg/KsrMzvCwX">Discord 社区</a>
  </p>
</div>

<div align="center">
  <img src="docs/img/poster.png" alt="Miorahub" width="800" />
</div>

## 简介

Miorahub 是一款基于 Kotlin 与 Jetpack Compose 构建的原生 Android AI 客户端，将日常多模型对话与面向代码、文件及终端的 Agent 工作区整合在同一应用中。

## 主要功能

- **多服务商接入**：支持 OpenAI、Google Gemini、Anthropic Claude、OpenRouter 等主流接口格式，支持自定义 Base URL、请求头与请求体参数。
- **对话与上下文管理**：支持长期记忆整理、跨会话历史检索、上下文后台自动压缩，支持导入 SillyTavern 角色卡与提示词预设。
- **多形态工作区**：支持在同一会话内切换对话模式与工作模式，提供三种工作区后端：
  - **本机项目**：直接在 Android 本地读写、检索与编辑文件，内置多文件 HTML / CSS / JS 本地实时预览；
  - **本地 Linux**：基于 PRoot 的本地 Linux 容器环境，支持完整命令行工具链；
  - **远程 SSH**：连接远程 Linux / VPS 服务器执行文件与终端操作。
- **工具权限控制**：工作区支持按单个工具配置自动放行，也支持开启全局免审批（YOLO）模式。
- **手机文件整理与回收站**：工作模式下支持无需安装 Linux 直接访问手机存储，内置空间概览、残留安装包与临时文件扫描、大文件与 SHA-256 重复文件查重；移动与清理操作强制确认并展示体积，删除默认移入应用回收站且保护系统与相册核心根目录。
- **Phone Use**：工作模式下可通过 Android 无障碍服务读取屏幕并辅助操作其他应用（支付与银行类应用默认隔离）。
- **扩展与渲染**：支持 MCP（Model Context Protocol）、Skills、多搜索引擎接入（Exa、Tavily、Brave、LinkUp、Perplexity、智谱等）、图像与视频生成，以及 Markdown、代码高亮、LaTeX 与 Mermaid 渲染。
- **备份与迁移**：支持完整本地数据备份与恢复，兼容 RikkaHub 备份文件迁入。

## 安装说明

前往 [GitHub Releases](https://github.com/Mitasul/Miorahub/releases) 下载对应架构的 APK 安装包（常规 Android 设备选择 `arm64-v8a` 即可）。新版安装包支持直接覆盖旧版安装并保留本地数据。

## 开源许可

本项目基于 [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) 二次开发，遵循 [GNU Affero General Public License v3.0](LICENSE)（AGPL-3.0）协议开源。
