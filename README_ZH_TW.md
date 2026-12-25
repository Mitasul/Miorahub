<div align="center">
  <img src="docs/icon.png" alt="Miorahub" width="96" />
  <h1>Miorahub</h1>
  <p>原生 Android 大模型與 Agent 用戶端</p>
  <p>
    <a href="README.md">English</a> · <a href="README_ZH_CN.md">简体中文</a> · <strong>繁體中文</strong>
  </p>
  <p>
    <a href="https://github.com/Mitasul/Miorahub/releases">下載安裝檔 (Releases)</a> · <a href="https://discord.gg/KsrMzvCwX">Discord 社群</a>
  </p>
</div>

<div align="center">
  <img src="docs/img/poster.png" alt="Miorahub" width="800" />
</div>

## 簡介

Miorahub 是一款基於 Kotlin 與 Jetpack Compose 開發的原生 Android AI 用戶端，將日常多模型對話與面向程式碼、檔案及終端機的 Agent 工作區整合於同一應用程式中。

## 主要功能

- **多供應商接入**：支援 OpenAI、Google Gemini、Anthropic Claude、OpenRouter 等主流介面格式，支援自訂 Base URL、請求標頭與請求內容參數。
- **對話與上下文管理**：支援長期記憶整理、跨對話歷史檢索、背景上下文自動壓縮，支援匯入 SillyTavern 角色卡與提示詞預設。
- **多形態工作區**：支援在同一對話內切換對話模式與工作模式，提供三種工作區後端：
  - **本機專案**：直接在 Android 本機讀寫、檢索與編輯檔案，內建多檔案 HTML / CSS / JS 本機即時預覽；
  - **本機 Linux**：基於 PRoot 的本機 Linux 容器環境，支援完整命令列工具鏈；
  - **遠端 SSH**：連線遠端 Linux / VPS 伺服器執行檔案與終端機操作。
- **工具權限控制**：工作區支援依單一工具設定自動放行，亦支援開啟全域免審批（YOLO）模式。
- **手機檔案整理與回收筒**：工作模式下支援免安裝 Linux 直接存取手機儲存空間，內建空間概覽、殘留安裝檔與暫存檔掃描、大型檔案與 SHA-256 重複檔案查重；移動與清理操作強制確認並顯示體積，刪除預設移入回收筒且保護系統與相簿核心根目錄。
- **Phone Use**：工作模式下可透過 Android 無障礙服務讀取螢幕並輔助操作其他應用程式（支付與銀行類應用預設隔離）。
- **擴充與渲染**：支援 MCP（Model Context Protocol）、Skills、多搜尋引擎接入（Exa、Tavily、Brave、LinkUp、Perplexity、智譜等）、影像與影片生成，以及 Markdown、程式碼高亮、LaTeX 與 Mermaid 渲染。
- **備份與遷移**：支援完整本機資料備份與還原，相容 RikkaHub 備份檔遷入。

## 安裝說明

前往 [GitHub Releases](https://github.com/Mitasul/Miorahub/releases) 下載對應架構的 APK 安裝檔（一般 Android 裝置選擇 `arm64-v8a` 即可）。新版安裝檔支援直接覆蓋舊版安裝並保留本機資料。

## 開源授權

本專案基於 [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) 二次開發，採用 [GNU Affero General Public License v3.0](LICENSE)（AGPL-3.0）授權開源。
