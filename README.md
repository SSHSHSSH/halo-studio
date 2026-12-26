<p align="center">
  <img src="app/src/main/res/drawable/ic_launcher_foreground.xml" width="96" alt="Halo Studio" />
</p>

<h1 align="center">Halo Studio</h1>

<p align="center">为 Halo 博客打造的原生安卓管理客户端，写文章、发文章、看数据，手机上全搞定。</p>

<p align="center">
  简体中文 · English（README.en.md 计划中）
</p>

<p align="center">
  <a href="https://github.com/SSHSHSSH/halo-studio/releases/latest"><img src="https://img.shields.io/github/v/release/SSHSHSSH/halo-studio?style=flat-square&label=release" alt="Release" /></a>
  <a href="https://github.com/SSHSHSSH/halo-studio/releases"><img src="https://img.shields.io/github/downloads/SSHSHSSH/halo-studio/total?style=flat-square&logo=github" alt="Downloads" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/SSHSHSSH/halo-studio?style=flat-square" alt="License" /></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-green?style=flat-square" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Halo-2.x-blue?style=flat-square" alt="Halo 2.x" />
</p>

<p align="center">
  <a href="https://github.com/SSHSHSSH/halo-studio/releases/latest">下载</a> ·
  <a href="https://github.com/SSHSHSSH/halo-studio/releases">更新日志</a> ·
  <a href="https://www.halo.run">Halo 官网</a> ·
  <a href="https://github.com/SSHSHSSH/halo-studio/issues">反馈问题</a>
</p>

> **非官方声明**：Halo Studio 是非官方第三方客户端，与 Halo 官方无关；使用你自己的管理员账号，通过 Halo 官方接口连接你的博客，社区版即可使用，不破解、不绕过任何付费功能。

> Halo Studio is a free, open-source native Android client for [Halo](https://www.halo.run) blogs. Write and publish posts with a dual Markdown / rich-text editor, preview before publishing, keep local drafts with version history, and switch between multiple sites — in an Apple-inspired interface with real Liquid Glass.

<!-- 截图占位：发布时在此处放 3–4 张真机截图（首页概览 / 文章列表 / 编辑器 / 文章预览），
     深色模式优先，文件放 docs/screenshots/，宽度约 200px 并排展示：
<p align="center">
  <img src="docs/screenshots/home.png" width="200" alt="首页概览" />
  <img src="docs/screenshots/posts.png" width="200" alt="文章列表" />
  <img src="docs/screenshots/editor.png" width="200" alt="双模式编辑器" />
  <img src="docs/screenshots/preview.png" width="200" alt="文章预览" />
</p>
-->

## ✨ 功能亮点

- **双模式编辑器**：富文本与 Markdown 随时切换、内容互转不丢失，工具栏按 Apple 设计语言自绘，标题、列表、引用、代码、链接、图片一应俱全。
- **边写边预览**：编辑器内一键看渲染效果，发布前先确认读者看到的样子。
- **草稿不怕丢**：自动保存到本地，每篇文章保留历史版本，写到一半退出、误删改错都能恢复。
- **发布不等待**：点完发布回列表后台继续发，进度胶囊实时显示，失败保留草稿可重试；弱网自动重试，错误提示说人话。
- **长按快捷菜单**：文章列表长按即可预览、编辑、发布 / 取消发布、看历史版本、删除。
- **文章设置完整**：链接别名、分类与标签（可新建）、封面图、摘要、置顶、允许评论、可见性，一次填完。
- **多站点切换**：一个 App 管理多个 Halo 博客，登录状态各自加密保存，切换免输密码；站点地址自己添加，不写死。
- **液态玻璃与手感**：真背景模糊与折射的液态玻璃底栏（三档强度可选）、深色模式跟随系统、侧滑返回跟手、Tab 切换动画、指纹解锁。

## 适合谁

适合 Halo 社区版与专业版站长、习惯在手机上写博客的作者、同时维护多个站点的管理者，以及喜欢 Apple 设计风格、追求原生手感的安卓用户。

## 📥 下载

前往 [Releases](https://github.com/SSHSHSSH/halo-studio/releases/latest) 下载最新版 `HaloStudio-vX.Y.Z.apk`，覆盖安装即可，已保存的站点与登录不会丢失。首次安装需允许「安装未知应用」。

- 系统要求：Android 8.0 及以上（液态玻璃折射效果在新系统上更完整，低版本自动降级）
- 服务端要求：Halo 2.x（社区版可用）

## 🚀 快速开始

1. 安装 APK 并打开 Halo Studio。
2. 点「添加博客」，输入你的 Halo 站点地址。
3. 用管理员账号登录，开始写文章。

## ❓ 常见问题

- **社区版能用吗？** 能。Halo Studio 走 Halo 官方接口，社区版与专业版服务端都可连接。
- **账号安全吗？** 管理员密码只用于登录、不存储；登录会话加密保存在本机，App 直连你自己的博客服务器，不经过任何第三方中转。
- **和官方 App 有什么区别？** 官方移动端为专业版功能；Halo Studio 是免费开源的第三方选择，功能以日常写作与管理优先。
- **登录失败怎么办？** 先确认站点地址能在浏览器打开、账号为管理员账号；仍失败请到 [Issues](https://github.com/SSHSHSSH/halo-studio/issues) 附上 Halo 版本与报错提示反馈。

## 🗺️ 路线图

- [x] 登录与多站点切换、指纹解锁
- [x] 首页数据概览、文章列表
- [x] 双模式编辑器、草稿自动保存与历史版本、预览、发布 / 取消发布
- [ ] 评论管理
- [ ] 附件管理
- [ ] 分类与标签管理、独立页面
- [ ] 主题与系统设置

## 🛠️ 从源码构建

环境要求：JDK 17、Android SDK（compileSdk 37.2、build-tools 37.0.0）、Gradle 9.9.3。

```bash
git clone https://github.com/SSHSHSSH/halo-studio.git
cd halo-studio
gradle assembleRelease
```

APK 产物位于 `app/build/outputs/apk/release/`。推送到 `main` 分支后，GitHub Actions 会自动构建并发布带 APK 的 Release。

## 🤝 参与贡献

欢迎通过 [Issues](https://github.com/SSHSHSSH/halo-studio/issues) 反馈问题与建议（请附 Halo 版本、手机型号与复现步骤），Pull Request 同样欢迎。如果 Halo Studio 对你有帮助，点个 Star 就是最好的支持 ⭐

## 🙏 致谢

- [Halo](https://github.com/halo-dev/halo)：强大的开源建站工具与官方接口
- [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)：液态玻璃效果（Apache-2.0）
- [compose-rich-editor](https://github.com/MohamedRejeb/compose-rich-editor)：富文本编辑核心（Apache-2.0）

## 📄 许可证

[Apache-2.0](LICENSE)
