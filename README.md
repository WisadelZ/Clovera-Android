# Clovera v3.0.0-beta.1 - 多源漫画、插画与小说浏览下载工具 📚

一个开源免费的**安卓端**多源浏览、在线阅读、下载与 PDF 合并工具，内置禁漫（JM）与 Pixiv 两个内容源。

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://www.gnu.org/licenses/gpl-3.0)
[![Android](https://img.shields.io/badge/Android-7.0%2B-green.svg)](https://www.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-blue.svg)](https://kotlinlang.org/)

## ✨ 特性

- **双内容源**：探索页顶部可在「禁漫 / Pixiv」之间切换。
  - **禁漫（JM）**：搜索、日榜 / 周榜 / 月榜、详情与评论、在线浏览、下载与 PDF 合并。
  - **Pixiv**：插画 / 漫画 / 小说主页、搜索（含用户与 ID 直达）、排行榜、详情与评论、画师主页、系列页、小说阅读器与新作关注流。
- **Pixiv 登录**：应用内打开官方登录页或导入 Cookie；支持服务端书签 / 收藏、关注 / 粉丝、书签标签管理与导出书签与收藏。
- **应用内网络代理**：设置页可开启 HTTP / SOCKS5 代理并测试已保存配置，禁漫与 Pixiv 请求都会按代理发出。
- **Pixiv 安全模式（SFW）**：开启后隐藏并拦截 R18 内容。
- **收藏与书签**：服务端书签 / 收藏、点赞、关注 / 取消关注、书签标签管理，以及本地阅读书签。
- **下载与 PDF**：支持选章下载或合并整本、可选合并 PDF / 不保留图片；断点续传、失败自动补下与完整性校验；任务中心支持批量操作。
- **资源管理器**：显示并筛选来源（禁漫 / Pixiv），支持按全部 / 单章节 / 多章节筛选、搜索、排序与直接删除。
- **阅读体验**：禁漫阅读器与 Pixiv 插画浏览层支持双指缩放、平移与双击缩放；小说阅读器支持字号、行距与背景设置。
- **账号与本地数据**：禁漫多账号切换与每日签到；标签收藏、浏览历史、待读与继续阅读进度保存在本机，可在设置页导出 / 导入配置与本地数据，或云同步到配套网站账号。
- **邮件推送**：下载完成后可将 PDF 发送到指定邮箱（兼容 QQ、163 等）。
- **界面**：简体中文 / 繁体中文 / 英文，浅色 / 深色 / 跟随系统。

## 🚀 快速开始

### 使用预编译版本（推荐）

1. 访问 [Releases](https://github.com/WisadelZ/Clovera-Android/releases) 页面
2. 按手机架构选择安装包（需 Android 7.0 及以上）：
   - `Clovera-Android-v3.0.0-beta.1-arm64-v8a.apk` —— 仅 arm64-v8a（绝大多数真机选它）
   - `Clovera-Android-v3.0.0-beta.1-x86_64.apk` —— 仅 x86_64
   - `Clovera-Android-v3.0.0-beta.1.apk` —— 双架构（不确定时选它）

> 如果你清楚你的手机架构，请选择对应架构安装包，体积最小；不确定就选不带架构名的双架构包。

### 从源码构建

```bash
git clone https://github.com/WisadelZ/Clovera-Android.git
cd Clovera-Android
./gradlew assembleRelease   # 一次产出 arm64-v8a / x86_64 / 双架构 3 个包
```

构建依赖：JDK 17、Android SDK（compileSdk 37）、Chaquopy 17（内嵌 CPython 3.11）。
Chaquopy 需要构建机有同主次版本的 Python，可用 `-Pchaquopy.buildPython=<路径>` 指定。

## 📖 使用说明

- **基本流程**：探索页选择内容源并搜索 / 浏览 → 进入详情 → 在线浏览或下载 → 在「下载」页与任务中心查看进度 → 在「资源管理器」管理本地文件。
- **账号**：底部「账号」页管理禁漫登录、Pixiv 登录与签到；右上角齿轮进入设置（通用 / 账号与平台 / 网络 / 数据与备份 / 存储 / 软件更新 / 关于）。
- **网络代理**：设置 → 网络 → 网络代理，选择 HTTP / SOCKS5 并填写地址端口；保存后生效，测试连接只测试已保存配置。
- **备份**：设置 → 数据与备份可导出 / 导入配置与本地收藏数据，或导出 Pixiv 书签与收藏备份；账号凭据不会随配置导出。

## ⚙️ 配置说明

首次运行会自动生成 `conf.yml`（应用私有目录 `files/config/`），一般无需手动编辑，在设置页调整即可。
登录账号、Pixiv Cookie 与同步令牌加密保存在本机，不写入 `conf.yml`，换机或卸载后无法解密，详见 [SECURITY.md](SECURITY.md)。

## 🔧 技术栈

Kotlin 2.4 + Jetpack Compose（界面 / 平台层）与 Python 3.11（业务核心，Chaquopy 内嵌）；
核心库包括 jmcomic、requests、img2pdf + pypdf、Pillow、pycryptodome、PyYAML；minSdk 24 / targetSdk 36。

## 🙏 反馈与建议

**本仓库只接受 Issue**：[Issues](https://github.com/WisadelZ/Clovera-Android/issues)。
**不接受 Fork 与 Pull Request** —— 本仓库不合并第三方改动；许可证层面 GPLv3 仍允许衍生作品，
但对外发布的修改版须同样以 GPLv3 开源。

## 📄 许可证

GNU General Public License v3.0 or later，完整条款见 [COPYING](COPYING)，第三方依赖见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

**注意**：本工具仅用于学习研究，请遵守网站的使用条款，尊重版权和创作者权益。
