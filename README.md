<div align="center">
  <img src="docs/icon.png" alt="Miorahub Icon" width="100" />
  <h1>Miorahub</h1>

A native Android LLM & Agent client combining unrestricted chat with full-featured Local & SSH/VPS Workspaces 🤖💬

[简体中文](README_ZH_CN.md) | [繁體中文](README_ZH_TW.md) | English
</div>

<div align="center">
  <img src="docs/img/poster.png" alt="Miorahub" width="800" />
</div>

## 🚀 Download

🔗 **[Download Latest APK from GitHub Releases](https://github.com/Mitasul/Miorahub/releases)** · 💬 **[Join Discord](https://discord.gg/KsrMzvCwX)**

> Supports direct in-place upgrade over previous Miorahub builds with all chats, providers, memories, and workspaces preserved.

## ✨ Key Features

- 🎨 **Material 3 Expressive UI**: Built natively with Jetpack Compose for smooth animations and clean multi-language design.
- 🔄 **Clean & Open Multi-Provider Support**: Full custom API / Base URL / headers / body customization (OpenAI, Google Gemini, Anthropic Claude, OpenRouter, etc.) with zero locked-in or promotional providers.
- 💬 **Unrestricted Chat & Personalization**:
  - Clean chat experience without intrusive client-side content filters; long-term memory, dated cross-chat recall, and history search work across any enabled provider;
  - Configurable background context auto-compression under **`+ → Compress history`** (64K tokens by default) while keeping original messages intact;
  - SillyTavern character card & prompt preset JSON import, drag-to-reorder prompt blocks with live draft preview, and batch management for models and conversations.
- 🛠️ **Agentic Work Mode (Local Project / PRoot Linux / SSH VPS)**:
  - **Native Local Projects**: Read, edit, search, move, and manage files directly on Android without Linux, complete with `AGENTS.md` context injection and live multi-file HTML/CSS/JS/ES Module WebView preview;
  - **Local PRoot Linux & Remote SSH/VPS**: Seamlessly switch between local Linux containers and remote SSH/VPS servers right from the workspace picker;
  - **⚡ YOLO Mode & Granular Auto-Approval**: Toggle workspace-wide `YOLO` auto-execution (including MCP tools) from the workspace bar, configure per-tool auto-approval switches, or tap **"Always Allow"** directly on pending tool cards.
- 📱 **Phone Use**: Quick `Phone Use` toggle and permission guide right inside the Work Mode **`+`** sheet, enabling AI screen reading and cross-app automation (while keeping payment and banking apps isolated).
- 🧩 **Rich Ecosystem**: MCP servers, Skills, integrated web search (Exa, Tavily, Zhipu, Brave, LinkUp, Perplexity, etc.), image & video generation, rich Markdown / LaTeX / Mermaid rendering, and backup migration with automatic local recovery snapshots.

## 📄 License

Customized based on [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) and licensed under the [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0).
