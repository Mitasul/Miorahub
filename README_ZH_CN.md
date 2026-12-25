<div align="center">
  <img src="docs/icon.png" alt="Miorahub 图标" width="100" />
  <h1>Miorahub</h1>

原生 Android 大模型与智能体客户端，兼顾纯粹自由的对话体验与强大的本地 / VPS 工作区 🤖💬

[English](README.md) | [繁體中文](README_ZH_TW.md) | 简体中文
</div>

<div align="center">
  <img src="docs/img/poster.png" alt="Miorahub" width="800" />
</div>

## 🚀 下载安装

🔗 **[前往 GitHub Releases 下载最新 APK 安装包](https://github.com/Mitasul/Miorahub/releases)** · 💬 **[加入 Discord 社区](https://discord.gg/KsrMzvCwX)**

> 支持直接覆盖安装过往 Miorahub 安装包，会话、渠道、记忆与工作区数据完整保留。

## ✨ 核心特性

- 🎨 **Material 3 Expressive 设计**：原生 Jetpack Compose 打造，流畅丝滑的动画与多语言界面。
- 🔄 **纯净开放的多渠道支持**：完全开放自定义 API / Base URL / 请求头与请求体（兼容 OpenAI、Gemini、Claude 等），剔除一切强制锁死或推广渠道。
- 💬 **纯粹自由的对话模式**：
  - 无过度防御与无意义内容拦截，所有已启用渠道均可自由使用个性化长期记忆、跨对话按日期回顾与历史搜索；
  - 支持在「`＋` → 压缩历史」自定义上下文自动压缩阈值（默认 64K tokens），后台静默整理前文并保留原始消息；
  - 支持 SillyTavern（酒馆）角色卡与提示词预设 JSON 导入、代码块拖拽排序与草稿实时预览，以及模型与历史会话长按批量管理。
- 🛠️ **全功能智能体工作模式（本地 / Linux / SSH VPS）**：
  - **本机轻量项目**：无需安装 Linux，提供完整的文件读写、局部编辑、搜索、目录管理与 `AGENTS.md` 自动注入，内置多文件 HTML/CSS/JS/ES Module 本地实时预览；
  - **PRoot Linux 与远程 SSH / VPS 工作区**：在同一对话中一键切换本地 Linux 沙盒或远程 VPS 服务器工作区；
  - **⚡ YOLO 模式与细粒度自动审批**：支持工作区顶栏一键开启 `YOLO` 全自动执行（含 MCP 工具）、按单工具独立设置自动放行，或在聊天审批卡片上一键点击「始终允许」。
- 📱 **Phone Use 操控手机**：工作模式 `＋` 面板内置 `Phone Use` 快捷开关与权限直达引导，支持 AI 读屏与跨应用辅助操作（保留支付与银行类敏感应用安全隔离）。
- 🧩 **丰富生态扩展**：全面支持 MCP 服务、Skills 技能包、多搜索引擎（Exa、Tavily、智谱、Brave、LinkUp、Perplexity 等）、图片与视频生成、Markdown / LaTeX / Mermaid 渲染，以及旧版备份安全迁入（覆盖前自动保留本机恢复副本）。

## 📄 开源许可

本项目基于上游 [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) 进行二次开发与深度定制，遵循 [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0) 协议开源。
