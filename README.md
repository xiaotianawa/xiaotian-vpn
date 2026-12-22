# 小天免费VPN（小天VPN）

<p>
  <img src="https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white" alt="Platform">
  <img src="https://img.shields.io/badge/minSdk-24-3DDC84" alt="minSdk">
  <img src="https://img.shields.io/badge/Kotlin-2.3.21-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/Core-mihomo-00B8D9" alt="Core">
  <img src="https://img.shields.io/badge/License-see%20below-lightgrey" alt="License">
</p>

一款基于 [mihomo（Clash.Meta）](https://github.com/MetaCubeX/mihomo) 内核的 Android VPN 客户端。
**永久免费，无需注册账号 / 无需登录**，打开 App 即可一键连接。

- 客户端（Android App）**开源**，方便学习和二次开发；
- 服务端 / 后端接口**不开源**，可自行搭建或改造（见 [后端接口说明](#后端接口说明)）。

> ⚠️ **免责声明**：本项目仅供学习、研究与技术交流使用，请勿用于任何违法违规用途。使用前请自行了解并遵守所在地的法律法规。

---

## 目录

- [功能特性](#功能特性)
- [工作原理](#工作原理)
- [项目结构](#项目结构)
- [快速开始](#快速开始)
- [签名配置](#签名配置)
- [后端接口说明](#后端接口说明)
- [自定义与二次开发](#自定义与二次开发)
- [权限说明](#权限说明)
- [常见问题](#常见问题)
- [致谢](#致谢)
- [许可证](#许可证)

---

## 功能特性

### 首页 · 一键连接

| 功能 | 说明 |
|---|---|
| 一键连接 / 断开 | 大按钮开关，状态实时显示：未连接 / 正在连接 / 已连接 |
| 自动选择线路 | 默认「自动选择」，按节点测速结果挑最快的线路 |
| 手动选择线路 | 线路列表按地区分类展示，实时显示每条线路的延迟 |
| 重新测速 | 线路弹窗右上角刷新，对全部线路重新测延迟；测速结果本地缓存，进入 App 时自动测 |
| 实时流量 | 首页显示当前下载 / 上传速度和当前线路延迟 |
| 转发统计 | 累计本次连接的转发总量（上传 + 下载），断开后清零 |

### 设置

| 功能 | 说明 |
|---|---|
| 启动后自动连接 | 打开 App 时若已授权过 VPN 权限，直接自动连接 |
| 连接模式 | **智能分流**：完全按服务器下发的规则分流；**全局模式**：除局域网外全部走当前线路 |
| 分应用代理 | 三档模式：允许全部应用 / 仅代理已选应用 / 不代理已选应用；支持搜索、按应用名排序、仅列出申请了联网权限的应用 |
| 分享给好友 | 微信、QQ、X（推特）、复制链接、系统分享面板；无需接入各平台 SDK |
| 检查更新 | 手动检查新版本，有新版本弹窗提示，支持强制更新 |
| 常见问题 | 内置浏览器打开 FAQ 页面 |
| 节点运行状态 | 内置浏览器打开节点状态页 |
| 开源地址 | 用系统默认浏览器打开项目开源地址 |
| 小天VPN官网 | 内置浏览器打开官网 |

### 配置

| 功能 | 说明 |
|---|---|
| 本地线路配置 | 显示当前线路数量、上次更新时间、下次更新时间 |
| 自动更新线路 | 后台定时更新配置，更新间隔可自定义（默认 720 分钟 / 12 小时，最低 15 分钟） |
| 手动更新 | 「立即更新」强制拉取最新配置并重新测速；失败时继续使用本地旧配置 |
| 后台更新通知 | 后台更新成功后，在通知栏提示「代理配置已更新」及线路变化（新增 / 移除 / 总数） |

### 公告与更新

| 功能 | 说明 |
|---|---|
| 开屏公告 | 打开 App 时从服务器拉取公告弹窗，支持部分 Markdown：**加粗**、标题、列表、链接、图片 |
| 公告显示策略 | 默认每次打开都弹；可设置 `showOnce` 同一条只弹一次；可设置 `closable:false` 不可关闭（强制公告） |
| 版本更新 | 启动时静默检查 + 设置页手动检查；低于 `minVersionCode` 为强制更新（断网也无法绕过） |
| 更新弹窗 | 显示版本号与更新说明，点击「立即更新」跳转下载地址 |

### 体验细节

- 深色 / 浅色主题自适应、全面屏沉浸式布局
- 首次启动自动申请通知权限（Android 13+）
- VPN 运行时有常驻通知栏，显示当前线路和实时流量，可直接断开
- 线路配置本地缓存，打开 App 不用等网络；配置解析失败或更新失败时自动回退
- 纯原生 View + Material 组件，**除 AndroidX / Material 外无第三方网络、JSON、图片依赖**（使用系统 `HttpURLConnection`、`org.json`）

---

## 工作原理

```
┌────────────────────────────── Android App ──────────────────────────────┐
│                                                                          │
│  MainActivity / HomeFragment / ConfigFragment / ProfileFragment          │
│                              │                                           │
│                        VpnManager（状态唯一入口）                         │
│                              │                                           │
│                       XtVpnService (VpnService)                          │
│           建立 TUN 设备 → 拿到 fd（detachFd）→ 交给内核启动              │
│                              │                                           │
│             MihomoCore（反射调用 mihomocore.aar 的静态方法）              │
│                              │                                           │
│             mihomo 内核（Go + gomobile 编译，运行在 App 进程内）          │
│                 TUN 读写 → 节点代理 → 分流规则                            │
│                                                                          │
└──────────────────────────────────────────────────────────────────────────┘
                               │
                         服务器下发配置
                      GET /v1/config（yaml）
```

- 内核由 [`mihomo-core/`](mihomo-core/README.md) 目录下的 Go 代码用 `gomobile` 编成 `mihomocore.aar`，详见该目录的 README。
- 节点、代理组、DNS、分流规则**全部来自服务器下发的 yaml**，App 内不内置任何节点和规则。
- App 自身始终被排除在 VPN 之外，避免内核连接节点服务器的 socket 又被路由回 TUN 形成死循环。
- 权限与安全：内核不开放本地监听 / 控制面板端口（`mixed-port`、`external-controller` 等已被移除），其他 App 无法控制内核。
- 测速：不建立 VPN 连接也能测量节点延迟（内核临时创建出站访问 `generate_204`）。
- 配置更新：使用系统 `JobScheduler` 定时检查，有网络才触发，重启手机后自动恢复；系统省电策略可能使实际更新时间略有延后。

---

## 项目结构

```text
.
├── app/
│   ├── build.gradle.kts              # App 模块构建脚本
│   ├── proguard-rules.pro            # R8 混淆规则
│   ├── libs/                         # 放置 mihomocore.aar（需自行编译，不随仓库提供）
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/mihomo/country.mmdb   # 内置 GeoIP 库
│       ├── res/                         # 布局、图标、字符串、颜色、主题
│       └── java/com/xiaotian/vpn/
│           ├── MainActivity.kt          # 底部三个 Tab：首页 / 配置 / 设置
│           ├── net/
│           │   ├── Api.kt               # 后端地址与 HTTP 读取
│           │   ├── Announcement.kt      # 公告接口解析
│           │   └── AppUpdate.kt         # 版本更新接口解析
│           ├── ui/
│           │   ├── HomeFragment.kt      # 首页：连接、线路、流量
│           │   ├── ConfigFragment.kt    # 配置：线路数量、更新时间、更新间隔
│           │   ├── ProfileFragment.kt   # 设置页
│           │   ├── PerAppActivity.kt    # 分应用代理
│           │   ├── ShareSheet.kt        # 分享给好友
│           │   ├── AnnouncementDialog.kt / AnnouncementContent.kt  # 公告弹窗与 Markdown 渲染
│           │   ├── UpdateDialog.kt      # 版本更新弹窗
│           │   └── WebActivity.kt       # 内置浏览器
│           ├── util/
│           │   ├── Prefs.kt             # 本地设置
│           │   ├── PerApp.kt            # 分应用代理设置
│           │   ├── RoutingMode.kt       # 智能分流 / 全局模式
│           │   ├── Links.kt             # 外部链接集中配置
│           │   └── Latency.kt / Format.kt / ImageLoader.kt / Ui.kt
│           ├── vpn/
│           │   ├── VpnManager.kt        # VPN 状态与线路选择
│           │   ├── XtVpnService.kt      # VpnService：TUN、通知栏、流量统计
│           │   ├── MihomoCore.kt        # 反射调用内核
│           │   ├── NodeRepository.kt    # 线路加载、缓存、测速、自动选线
│           │   ├── NodeCache.kt         # 本地配置缓存
│           │   ├── ConfigProfile.kt     # yaml → 线路列表
│           │   ├── ConfigUpdateService.kt  # 后台定时更新
│           │   └── UpdateNotifier.kt    # 更新通知
│           └── widget/                  # 自定义控件
├── mihomo-core/                      # Go 内核封装（gomobile → aar）
│   ├── core.go / profile.go / tools.go
│   ├── build.sh
│   ├── go.mod
│   └── README.md                     # 内核编译与合并规则说明
├── gradle/libs.versions.toml         # 依赖版本
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── gradlew
├── release.keystore                  # ⚠️ 示例签名证书，不要用于正式发布
└── release.properties                # ⚠️ 示例签名信息，不要用于正式发布
```

---

## 快速开始

### 环境要求

| 项目 | 版本 / 说明 |
|---|---|
| JDK | 17 |
| Android SDK | compileSdk 36，minSdk 24，targetSdk 36 |
| Gradle | 使用仓库自带 `gradlew`（AGP 9.3.1，Kotlin 2.3.21） |
| 内核编译（可选） | Go、Android NDK（使用 `gomobile`），或直接用 GitHub Actions 编译 |

### 1. 编译 VPN 内核（mihomocore.aar）

App 通过反射调用内核，**没有 aar 也能编译通过**，只是点击连接时会提示「缺少 VPN 内核」。
所以正式使用前需要先编译 AAR：

**方式一：GitHub Actions（推荐，本地不需要装 Go / NDK）**

把项目推到 GitHub → Actions → `build-mihomo-core` → Run workflow（可填内核版本）→ 下载 artifact `mihomocore-aar`，
把其中的 `mihomocore.aar` 放到 `app/libs/`。

**方式二：本地编译**

```bash
cd mihomo-core
export ANDROID_NDK_HOME=/path/to/ndk
./build.sh                         # 或 MIHOMO_VERSION=v1.19.xx ./build.sh
# 编译完成后把生成的 mihomocore.aar 复制到 app/libs/
```

详细说明见 [`mihomo-core/README.md`](mihomo-core/README.md)。

### 2. 配置后端地址

编辑以下常量（项目里已集中配置，改这几处即可）：

| 文件 | 常量 | 默认值 | 用途 |
|---|---|---|---|
| `net/Api.kt` | `BASE_URL` | `https://example.com` | 后端接口根地址（线路配置、公告、更新） |
| `util/Links.kt` | `OPEN_SOURCE` | 官网地址 | 设置页「开源地址」 |
| `util/Links.kt` | `OFFICIAL` | 官网地址 | 设置页「小天VPN官网」 |
| `util/Links.kt` | `FAQ` | 官网 `/wz/notice` | 设置页「常见问题」 |
| `util/Links.kt` | `NODE_STATUS` | 官网 `/wz/status` | 设置页「节点运行状态」 |
| `ui/ShareSheet.kt` | `SHARE_URL` | `https://example.com` | 分享文案里的下载地址 |

> `example.com` 是示例域名，必须改成你自己的域名。

### 3. 编译 App

```bash
# 调试包
./gradlew :app:assembleDebug

# 正式包
./gradlew :app:assembleRelease
```

Release 构建按 ABI 分包，产物位于 `app/build/outputs/apk/release/`：

| 文件 | 适用设备 |
|---|---|
| `app-arm64-v8a-release.apk` | 64 位 ARM 设备（现代手机优先安装） |
| `app-armeabi-v7a-release.apk` | 32 位 ARM 老设备 |

> 使用 Code On the Go / AndroidIDE 等手机端工具构建时，产物可能在 Gradle 的临时构建目录中，而不是项目目录下。可以用下面的命令查找并复制：
>
> ```bash
> find /data/user/0/com.itsaky.androidide/no_backup/gradle-build/ -name "*release*.apk" -exec cp -v {} /sdcard/Download/ \;
> ```

---

## 签名配置

正式发布 Release 包需要自己的签名证书。项目通过根目录的 `release.properties` 读取签名信息：

```properties
storePassword=你的密钥库密码
keyAlias=你的密钥别名
keyPassword=你的密钥密码
storeFile=release.keystore
```

生成自己的 keystore 后替换 `release.keystore` 和 `release.properties` 即可，`app/build.gradle.kts` 会自动读取。

> ⚠️ **重要**
> 1. 项目里自带的 `release.keystore` / `release.properties` 是系统默认生成的**示例签名**，**不要在正式发布时使用**，请替换成自己的签名。
> 2. 开源前请把 `release.properties` 里的密码改成占位符，并把真实 keystore 和密码加入 `.gitignore`。
> 3. 保管好 keystore 文件、密码、别名和密钥密码，丢失后无法给同一个包名的 App 发布更新。

---

## 后端接口说明

后端**不开源**，可以自己实现。App 只发 GET 请求，只用系统 `HttpURLConnection`，超时 8 秒连接 / 10 秒读取，响应最大 2MB。
把 `Api.BASE_URL` 指向你的域名后，需要提供以下 3 个接口：

### `GET /v1/config`

返回 mihomo 配置 yaml 原文（即 `xiaotian.yaml`），包含 `proxies`、`proxy-groups`、`dns`、`rules` 等。

- `proxies` 里每个节点必须有唯一的 `name`，以及 `server`、`port`；App 用 `name` 作为线路 ID；
- App 只读取 `proxies` 生成线路列表，连接时把整份 yaml 原样交给内核；
- 内核会按手机环境合并配置：写入 TUN（VpnService fd）、移除本地监听 / 控制面板字段、将所选的 `selected` 节点放到 `PROXY` 组第一位、合并 `hosts` 等，详见 [`mihomo-core/README.md`](mihomo-core/README.md)；
- 返回非 200、空内容或无法解析时，视为更新失败，App 会继续使用本地缓存的旧配置。

### `GET /v1/announcement`

返回 JSON 格式的公告，示例：

```json
{
  "enabled": true,
  "id": "2026-12-23-01",
  "title": "公告标题",
  "content": "**加粗文字**\n\n- 列表项\n- [链接](https://example.com)\n\n![图片说明](https://example.com/a.png)",
  "closable": true,
  "showOnce": false,
  "button": "知道了"
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `enabled` | boolean | 是否显示公告；`false` 或不传时 App 不弹窗 |
| `id` | string | 公告编号，每条公告不同；配合 `showOnce` 记录是否已读 |
| `title` | string | 标题，可留空 |
| `content` | string | 正文，支持简单 Markdown：空行分段、`#` 标题、`-`/`*` 列表、`**加粗**`、`[文字](链接)`、直接写网址、`![说明](图片)`（单独一行） |
| `closable` | boolean | 默认 `true`；`false` 时不显示关闭按钮，点外面 / 返回键都关不掉（直到服务端关掉公告） |
| `showOnce` | boolean | 默认 `false` 表示每次打开 App 都弹；`true` 表示用户关闭后同一条（按 `id`）不再弹 |
| `button` | string | 关闭按钮文字，留空默认「知道了」 |

> 请求会带时间戳参数并禁用缓存（`noCache`），服务端最好返回 `Cache-Control: no-cache`。
> 拉取失败、格式不对或没有公告时静默忽略，不影响 App 使用。公告里的链接会用系统浏览器打开，只允许 `http` / `https`。

### `GET /v1/update`

返回 JSON 格式的版本信息，示例：

```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "minVersionCode": 1,
  "title": "发现新版本",
  "content": "- 优化自动选择路线\n- 修复显示问题",
  "url": "https://example.com/xiaotian-1.1.0.apk"
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `versionCode` | number | 整数版本号，用于与已安装版本比较（必须大于当前 `versionCode` 才提示更新） |
| `versionName` | string | 展示给用户的版本名，会拼在标题后面显示 |
| `minVersionCode` | number | 允许运行的最低版本；当前版本低于它时为**强制更新**（无关闭按钮，断网也绕过不了） |
| `title` | string | 弹窗标题，留空默认「发现新版本」 |
| `content` | string | 更新说明，同样支持公告的简单 Markdown 写法 |
| `url` | string | 新版本 APK 下载地址，点击「立即更新」后用系统浏览器打开；非 http/https 时回退到官网地址 |

> **注意**：当前版本 App 解析的下载地址字段名是 **`url`**，不是 `apkUrl`；也没有读取 `enabled` 字段（不返回版本信息即可不提示）。
> 同步修改 `AppUpdate.kt` 中的字段名即可适配其他写法。
> 检查更新时若拉取失败，App 会回退使用上次缓存的强制更新信息。

---

## 自定义与二次开发

1. **改应用名 / 包名**
   - 应用名：`app/src/main/res/values/strings.xml` 中的 `app_name`、`app_name_short`
   - 包名 / applicationId：`app/build.gradle.kts` 中的 `namespace`、`applicationId`（同时需要改 `com.xiaotian.vpn` 源码包路径）
2. **改图标**：替换 `app/src/main/res/mipmap-*/ic_launcher*.webp` 与 `mipmap-anydpi-v26/ic_launcher*.xml`
3. **改颜色 / 主题**：`res/values/colors.xml`、`res/values-night/colors.xml`
4. **改后端与链接**：见上文 [配置后端地址](#2-配置后端地址)
5. **公告与更新弹窗**：属于原生控件 + 简易 Markdown 渲染（`AnnouncementContent.kt`），不使用 WebView
6. **更新 `versionCode` / `versionName`**：`app/build.gradle.kts` 的 `defaultConfig` 中修改，同时更新 `/v1/update` 返回值

---

## 权限说明

| 权限 | 用途 |
|---|---|
| `INTERNET`、`ACCESS_NETWORK_STATE` | 访问网络，获取配置 / 公告 / 更新 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | VPN 前台服务，常驻通知栏显示流量与状态 |
| `POST_NOTIFICATIONS` | Android 13+ 显示通知（首次启动时申请） |
| `RECEIVE_BOOT_COMPLETED` | 手机重启后恢复线路配置的后台定时更新 |
| `QUERY_ALL_PACKAGES` | 分应用代理需要读取已安装应用列表 |
| `com.android.permission.GET_INSTALLED_APPS` | 部分国产系统读取应用列表所需的运行时权限 |

---

## 常见问题

**1. 提示「缺少 VPN 内核：请把 mihomocore.aar 放进 app/libs 后重新编译」**

仓库不包含编译好的 `mihomocore.aar`，请参照 [mihomo-core/README.md](mihomo-core/README.md) 编译后放入 `app/libs/` 再重新打包。

**2. 首页提示「线路获取失败，点击重试」**

检查 `Api.BASE_URL` 是否已改成你自己的域名、`/v1/config` 是否能正常返回 yaml；第一次使用且没有本地缓存时必须有网络。

**3. 连接后无法上网 / 连不上**

- 检查节点是否可用、是否选择了正确的线路；
- 检查服务器下发的 yaml 是否包含有效的 `proxies` 和 `proxy-groups`；
- 分应用代理选择了「仅允许已选择的应用」但没有勾选应用时会禁止连接，请先勾选或改为「允许全部应用」；
- 国产系统可能需要在系统设置中允许本 App 后台运行、关闭电池优化。

**4. 后台更新不及时**

线路配置由系统 `JobScheduler` 调度，系统省电策略可能将触发时间延后；打开 App 回到前台时也会检查是否过期并静默更新。可在「配置 → 更新间隔」调整周期（默认 720 分钟，最低 15 分钟）。

**5. 32 位还是 64 位安装包？**

现代 Android 手机基本都是 64 位，选 `app-arm64-v8a-release.apk`；老旧设备选 `app-armeabi-v7a-release.apk`。

**6. 公告里的图片不显示**

公告图片只允许 `http` / `https` 链接，且需单独占一行；图片加载失败时不会显示占位。

**7. 在 Code On the Go / AndroidIDE 里找不到 APK**

构建产物在 Gradle 的构建目录里，不在项目文件夹内，见 [构建 App](#3-编译-app) 中的查找命令。

---

## 致谢

本项目参考并使用了以下开源项目 / 思路：

- [mihomo（Clash.Meta）](https://github.com/MetaCubeX/mihomo) —— VPN 内核
- [ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid) —— 内核集成、TUN 文件描述符传递、访问控制模式参考
- [FlClash](https://github.com/chen08209/FlClash) —— mihomo 内核 + VpnService 实现参考
- [v2rayNG](https://github.com/2dust/v2rayNG) —— 分应用代理页面交互参考
- Markwon —— 公告 / 更新说明的 Markdown 渲染思路参考
- xyzlf/ShareSDK —— 不接入平台 SDK 的系统分享实现参考

---

## 许可证

本项目使用 **GPL-3.0**，全文见 [`LICENSE`](LICENSE) 文件。

由于客户端包含 [mihomo](https://github.com/MetaCubeX/mihomo)（GPL-3.0）内核，发行版整体适用 GPL-3.0，分发时需一并提供对应源码。使用或分发前，请遵守所使用内核与第三方项目的许可协议。
