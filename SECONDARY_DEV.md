# RikkaHub 二次开发指南

本仓库基于上游开源项目 [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub)（AGPL-3.0 协议）初始化，已完成本地构建占位文件、固定签名密钥与 GitHub Actions 云端自动打包适配。

---

## 1. 模块目录速览

| 模块 / 目录 | 作用说明 |
| :--- | :--- |
| `app/` | Android 主工程：主界面路由、聊天页、设置页、数据库（Room / DataStore）、应用图标与名称 |
| `ai/` | 多厂商大模型接口适配层（OpenAI / Gemini / Anthropic 等请求与流式解析） |
| `ui/` & `material3/` | 通用 Compose UI 组件与 Material 3 Expressive 主题样式 |
| `workspace/` & `terminal/` | 本机项目、按需启用的 Linux 环境（PRoot）、SSH 工作区与终端模拟器 |
| `search/` | 联网搜索引擎集成（Exa、Tavily、Brave、智谱等） |
| `mediagen/` & `speech/` | 图像/视频生成与语音能力模块 |
| `document/` | 文档读取与解析模块 |
| `oauth/` | OAuth 登录授权模块 |

---

## 2. 常见二开修改位置

### 修改应用包名（实现与官方原版共存安装）
编辑 `app/build.gradle.kts` 中的 `defaultConfig`：
```kotlin
defaultConfig {
    applicationId = "com.你的名字.rikkahub" // 改掉这里即可与原版共存，无需改动 namespace
    ...
}
```
> GitHub Actions 工作流已自动根据 `applicationId` 动态生成匹配的 `google-services.json`，改包名后直接推送即可正常云端打包；本地如用 Android Studio 编译，同步更新 `app/google-services.json` 中的 `package_name` 即可。

### 修改应用名称与图标
- **名称**：修改 `app/src/main/res/values/strings.xml` 及 `values-zh/strings.xml` 中的 `app_name`。
- **图标**：替换 `app/src/main/res/mipmap-*` 下的图标资源（或使用 Android Studio 的 `Image Asset` 向导生成）。

---

## 3. 编译与打包方式

### 方式一：GitHub Actions 云端自动编译（推荐，免配本地 Android SDK）
1. 修改代码后直接提交并推送到 GitHub：
   ```bash
   git add .
   git commit -m "feat: 自定义功能修改"
   git push
   ```
2. 推送到主分支后会自动触发 **Build APK** 工作流（也可在 GitHub 仓库的 **Actions -> Build APK -> Run workflow** 手动点击触发）。
3. 构建完成后，前往仓库首页右侧的 **Releases -> Latest Build (自动构建)** 即可直接下载已签名的安装包（手机推荐下载 `app-github-arm64-v8a-release.apk`）。

### 方式二：本地 Android Studio 编译
- 本地已生成好签名文件 `app/app.key`、签名配置 `local.properties` 和占位 `app/google-services.json`（均在 `.gitignore` 中，不会泄露到公开仓库）。
- Android 工程已移除内置网页服务器，构建不再依赖 Node.js 或 pnpm。聊天 HTML 预览、局域网模型和 WebDAV 仍可使用。

---

## 4. 选择上游更新

从 `upstream` 获取更新，先按模块查看差异，再选择需要移植的提交。例如本次从 RikkaHub 3.4.1 选取了以下改动。

| 上游提交 | 引入内容 |
| --- | --- |
| `a09e4dc54` | 全文索引损坏时保护主数据库 |
| `7336c1857`、`5ba269024` | 更新上游 PRoot 预编译库，修正临时目录权限 |
| `7a8a55164` | 工作区批量导入、导出和新建文件夹 |
| `8248807a` | 保留 S3 备份目录，兼容原有默认路径 |

保留 MioraHub 的包名、签名配置、可删除的供应商列表和原版 ZIP 恢复流程。移植后检查旧对话分支、附件、项目文件、助手配置和记忆。缺失的本机项目可在文件页选择原目录补充。原版备份不含 Linux 环境，设备授权和 SSH 凭据可能需要重新设置。

---

## 5. 开源协议提醒

上游项目采用 **GNU Affero General Public License v3.0 (AGPL-3.0)**。在进行二次开发和公开分发安装包时，请保留仓库内的 `LICENSE` 文件与版权声明，并保持修改后的源代码公开。
