<div align="center">
  <img src="docs/icon.png" alt="Miorahub" width="96" />
  <h1>Miorahub</h1>
  <p>Native Android LLM &amp; Agent Client</p>
  <p>
    <strong>English</strong> · <a href="README_ZH_CN.md">简体中文</a> · <a href="README_ZH_TW.md">繁體中文</a>
  </p>
  <p>
    <a href="https://github.com/Mitasul/Miorahub/releases">Releases</a> · <a href="https://discord.gg/KsrMzvCwX">Discord</a>
  </p>
</div>

<div align="center">
  <img src="docs/img/poster.png" alt="Miorahub" width="800" />
</div>

## Overview

Miorahub is a native Android AI client built with Kotlin and Jetpack Compose, combining multi-provider LLM chat with local and remote agent workspaces.

## Features

- **Multi-Provider Support**: Compatible with OpenAI, Google Gemini, Anthropic Claude, OpenRouter, and custom endpoints with configurable Base URL, headers, and request body parameters.
- **Chat & Context Management**: Long-term memory consolidation, dated cross-conversation recall, automatic background context compression, and SillyTavern character card / prompt preset import.
- **Workspaces**: Switch between Chat Mode and Work Mode within a conversation across three workspace backends:
  - **Local Project**: Direct file read, search, and edit on Android with live multi-file HTML / CSS / JS WebView preview;
  - **Local Linux**: PRoot-based Linux container environment on device;
  - **Remote SSH**: Connect to remote Linux / VPS hosts for file and shell operations.
- **Tool Approval Controls**: Configure per-tool auto-approval or enable workspace-wide auto-execution (YOLO mode).
- **Phone Storage &amp; Recycle Bin**: Direct phone storage organization and junk/large/duplicate file scanning in Work Mode without Linux; mutations require confirmation with file size previews, protect system/album root directories, and move deleted items to a restorable Recycle Bin.
- **Phone Use**: Accessibility-based screen reading and cross-app interaction in Work Mode, with built-in isolation for banking and payment apps.
- **Extensions & Rendering**: MCP (Model Context Protocol), Skills, web search integration (Exa, Tavily, Brave, LinkUp, Perplexity, Zhipu, etc.), image & video generation, and Markdown, syntax highlighting, LaTeX, and Mermaid rendering.
- **Backup & Migration**: Local backup export/import with support for migrating from RikkaHub backups.

## Installation

Download the latest APK from [GitHub Releases](https://github.com/Mitasul/Miorahub/releases) (`arm64-v8a` for most modern Android devices). In-place upgrades over previous Miorahub releases are supported with local data preserved.

## License

Developed based on [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) and licensed under the [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0).
