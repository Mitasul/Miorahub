# RikkaHub 二次开发指南

本仓库基于上游开源项目 [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub)（AGPL-3.0 协议）初始化，已完成本地构建占位文件、固定签名密钥与 GitHub Actions 云端自动打包适配。

---

## 1. 模块目录速览

| 模块 / 目录 | 作用说明 |
| :--- | :--- |
| `app/` | Android 主工程：主界面路由、聊天页、设置页、数据库（Room / DataStore）、应用图标与名称 |
| `ai/` | 多厂商大模型接口适配层（OpenAI / Gemini / Anthropic 等请求与流式解析） |
| `ui/` & `material3/` | 通用 Compose UI 组件与 Material 3 Expressive 主题样式 |
| `workspace/` & `terminal/` | 本地 Linux Agent 环境（proot）与终端模拟器支持 |
| `search/` | 联网搜索引擎集成（Exa、Tavily、Brave、智谱等） |
| `mediagen/` & `speech/` | 图像/视频生成与语音能力模块 |
| `document/` | 文档读取与解析模块 |
| `web/` & `web-ui/` | 内置局域网/多端 Web 访问服务端与前端工程（基于 Node + pnpm） |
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
- **名称**：修改 `app/src/main/res/values/strings.xml` 及 `values-zh-rCN/strings.xml` 中的 `app_name`。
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
- 注意 `web` 模块在构建前会编译 `web-ui` 前端，本地编译前需确保已安装 Node.js 与 `pnpm`，并在 `web-ui/` 目录执行一次 `pnpm install`。

---

## 4. 同步上游官方更新

本地已为你添加 `upstream` 远端（指向 `https://github.com/rikkahub/rikkahub.git`），后续想拉取官方新功能时执行：

```bash
git fetch upstream
git merge upstream/master
```
如有代码冲突，解决后 `git commit` 并 `git push` 即可。

---

## 5. 开源协议提醒

上游项目采用 **GNU Affero General Public License v3.0 (AGPL-3.0)**。在进行二次开发和公开分发安装包时，请保留仓库内的 `LICENSE` 文件与版权声明，并保持修改后的源代码公开。
