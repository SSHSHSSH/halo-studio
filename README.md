# Halo 管理（Halo Admin）

一个原生安卓的 Halo 博客管理客户端，Apple 设计语言，液态玻璃底栏。

> **非官方第三方客户端**：本项目与 Halo 官方（凌霞软件）无关，未使用 Halo 官方代码，只是通过 Halo 的公开接口连接你自己的博客。Halo 是其权利方的商标。

An unofficial third-party Android client for managing a self-hosted [Halo](https://www.halo.run) blog: multi-site switching, fingerprint lock, liquid-glass tab bar, and a dual-mode (rich text / Markdown) editor with local autosave drafts.

## 功能

- **多站点管理**：添加任意 Halo 博客地址，站点卡片 + 底部选择器切换；每个站点登录会话单独加密保存（Android Keystore AES-GCM），切换免输密码；退出登录只退当前站点
- **管理员登录**：走 Halo 官方登录流程（密码 RSA 加密提交），密码不存储；可记住账号；设置里可开指纹登录（冷启动验证）
- **首页概览**：文章 / 评论 / 附件 / 访问数据卡片 + 最近文章
- **文章列表**：发布状态徽章、摘要、访问与评论数
- **双模式编辑器**：富文本 / Markdown 分段切换互转不丢内容；工具栏含标题、粗斜体、下划线、删除线、列表、引用、代码、链接、图片、撤销/重做
- **草稿自动保存**：编辑停顿自动存本地，草稿合并进文章列表（同一篇只留一份），点开接着写
- **发布流程**：slug、分类 / 标签多选并可新建，存草稿 / 发布 / 取消发布；发布可最小化，后台继续并显示进度，失败可重试；图片插入自动上传附件
- **液态玻璃底栏**：真背景模糊 + 折射 + 色散（Kyant0/AndroidLiquidGlass），无 / 标准 / 极致三档可调
- **Apple 设计语言**：Large Title 字阶、44dp 触控目标、深色模式跟随系统、预测式返回

## 使用

从 [Releases](../../releases) 下载 APK 安装，打开后点站点卡片添加你的 Halo 博客地址，用管理员账号登录即可。

## 构建

需要 JDK 17、Android SDK（compileSdk 37）、Gradle 9.9.3：

```bash
gradle assembleRelease
# APK 输出在 app/build/outputs/apk/release/
```

## 更新日志

### v0.2.1
- 底栏真 iPhone 比例：扁胶囊外框、选中胶囊横向拉长罩住图标 + 文字
- 文章设置新建分类 / 标签，创建后自动选中
- 发布可最小化：点发布立即返回列表，后台继续，悬浮胶囊显示进度 / 成功 / 失败重试；写请求超时放宽，修发布 timeout
- 本地草稿合并去重：同一篇只留一份，整合进文章列表卡片
- 通用版无预填域名，站点头像先试标准 favicon

### v0.2.0
- 双模式编辑器：富文本 / Markdown 切换互转，工具栏按 Apple 设计语言自绘
- 草稿本地自动保存 + 草稿箱恢复
- 发布流程：slug、分类 / 标签多选、存草稿 / 发布 / 取消发布
- 图片插入走附件上传
- 底栏改扁胶囊（仿 FlClash）

### v0.1.4
- 底栏外轮廓全圆角胶囊
- 指纹登录改冷启动验证，切后台不重新锁定

### v0.1.3
- 真多站点会话：切换博客免输密码，站点列表显示登录状态
- 液态玻璃换 Kyant0/AndroidLiquidGlass 真库（模糊 + 折射 + 色散）

### v0.1.2
- 登录键盘避让 + 显示/隐藏密码
- 指纹解锁修复
- 液态玻璃三档选项（无 / 标准 / 极致）
- 预测式返回
- 文章标题解析修复

### v0.1.1
- 登录密码 RSA 加密提交（与网页后台一致），修复 401
- 深色模式文字对比度修复

### v0.1.0
- 首版：站点选择器登录、指纹开关、首页概览、文章列表、悬浮玻璃底栏

## 致谢

- [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）— 液态玻璃效果
- [MohamedRejeb/compose-rich-editor](https://github.com/MohamedRejeb/compose-rich-editor)（Apache-2.0）— 富文本编辑器核心

## 许可证

[Apache-2.0](LICENSE)
