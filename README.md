<div align="center">

<img src="./docs/logo.svg" width="96" height="96" alt="Anki Force 图标">

# Anki Force

在其他应用上方定时弹出 AnkiDroid 单词卡，沿用原卡模板和语音，评分写回 AnkiDroid。

**[下载 APK][apk]** · [使用指南][guide] · [反馈问题][issues]

</div>

## 快速开始

1. 在 **Android 8 或更高版本**上安装 AnkiDroid，打开并导入牌组。建议使用 AnkiDroid 2.25.3 或更新版本。
2. 安装 Anki Force，按首页顶部的提示授权访问牌组并设置背词弹窗。
3. 勾选牌组，设置复习间隔和题量，点 **开启计划**。默认每 30 分钟答 5 次，点 **立即复习** 可以试一轮。

## 复习体验

- **轻提示**　半透明灰色词条从屏幕侧边滑出。可拖动吸边，点单词翻面，点喇叭重听。侧栏可按牌组预览字段，选择正反面内容和录音。
- **多牌组**　每轮覆盖有卡可学的所选牌组，按顺序或随机排列，逐组复习。
- **原卡与语音**　保留模板、图片和字体，点卡片里的 ▶ 即可重播录音。
- **回看与稍后复习**　点「上一张」可回看正反面。点「稍后 5 分钟」可保留本轮进度。

## 配置与构建

<details>
<summary>弹窗权限和媒体文件夹</summary>

| 入口 | 用途 |
| --- | --- |
| 更多 → 背词窗口 | 选择无障碍或已授权的 Root，在其他应用上方弹卡。仅使用 LSPosed 时，跨应用弹窗受系统限制。 |
| 更多 → 媒体文件夹 | 选择 AnkiDroid 的 `collection.media`、导入媒体文件，或通过 LSPosed、Root 自动查找。 |

使用 LSPosed 时，在管理器中启用 Anki Force、勾选 AnkiDroid 作用域，并重新打开两个应用。[详细设置][guide]

</details>

<details>
<summary>从源码构建</summary>

准备 JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0，在项目根目录运行以下命令。

```sh
./gradlew :app:assembleDebug
```

调试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。[发布构建与签名](docs/guide.md#从源码构建)

</details>

## 许可证

Anki Force 项目代码采用 GNU 通用公共许可证第 3 版（`GPL-3.0-only`）。[许可证全文](LICENSE)

[apk]: https://github.com/pingfanH/AnkiForce/releases/latest/download/AnkiForce.apk
[guide]: docs/guide.md
[issues]: https://github.com/pingfanH/AnkiForce/issues
