<div align="center">
  <img src="docs/icon.png" alt="Miorahub 圖示" width="100" />
  <h1>Miorahub</h1>

原生 Android 大模型與智慧體用戶端，兼顧純粹自由的對話體驗與強大的本機 / VPS 工作區 🤖💬

[English](README.md) | [简体中文](README_ZH_CN.md) | 繁體中文
</div>

<div align="center">
  <img src="docs/img/poster.png" alt="Miorahub" width="800" />
</div>

## 🚀 下載安裝

🔗 **[前往 GitHub Releases 下載最新 APK 安裝檔](https://github.com/Mitasul/Miorahub/releases)** · 💬 **[加入 Discord 社群](https://discord.gg/KsrMzvCwX)**

> 支援直接覆蓋安裝過往 Miorahub 安裝檔，對話、供應商、記憶與工作區資料完整保留。

## ✨ 核心特色

- 🎨 **Material 3 Expressive 設計**：原生 Jetpack Compose 打造，流暢細膩的動畫與多語系介面。
- 🔄 **純淨開放的多渠道支援**：完全開放自訂 API / Base URL / 標頭與請求內容（相容 OpenAI、Gemini、Claude 等），剔除一切強制鎖死或推廣渠道。
- 💬 **純粹自由的對話模式**：
  - 無過度防禦與無意義內容攔截，所有已啟用供應商皆可自由使用個人化長期記憶、跨對話依日期回顧與歷史搜尋；
  - 支援於「`＋` → 壓縮歷史」自訂上下文自動壓縮門檻（預設 64K tokens），背景自動整理前文並保留原始訊息；
  - 支援 SillyTavern（酒館）角色卡與提示詞預設 JSON 匯入、長按拖曳排序與草稿即時預覽，以及模型與歷史對話長按批次管理。
- 🛠️ **全功能智慧體工作模式（本機 / Linux / SSH VPS）**：
  - **本機輕量專案**：無需安裝 Linux，提供完整的檔案讀寫、局部編輯、搜尋、目錄管理與 `AGENTS.md` 自動注入，內建多檔案 HTML/CSS/JS/ES Module 本機即時預覽；
  - **PRoot Linux 與遠端 SSH / VPS 工作區**：在同一對話中一鍵切換本機 Linux 沙盒或遠端 VPS 伺服器工作區；
  - **⚡ YOLO 模式與細粒度自動審批**：支援工作區頂欄一鍵開啟 `YOLO` 全自動執行（含 MCP 工具）、依單一工具獨立設定自動放行，或於聊天審批卡片上一鍵點擊「始終允許」。
- 📱 **Phone Use 操控手機**：工作模式 `＋` 面板內建 `Phone Use` 快捷開關與權限直達引導，支援 AI 讀屏與跨應用輔助操作（保留支付與銀行類敏感應用安全隔離）。
- 🧩 **豐富生態擴充**：全面支援 MCP 服務、Skills 技能包、多搜尋引擎（Exa、Tavily、智譜、Brave、LinkUp、Perplexity 等）、圖片與影片生成、Markdown / LaTeX / Mermaid 渲染，以及舊版備份安全遷入（覆蓋前自動保留本機還原副本）。

## 📄 開源授權

本專案基於上游 [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) 進行二次開發與深度客製，採用 [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0) 授權開源。
