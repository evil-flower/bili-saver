# bili-saver

开源的安卓 B 站（哔哩哔哩）视频下载器：原生 APK，Kotlin + Jetpack Compose 界面（业务逻辑沿用 Java 后端），
液态玻璃底栏使用 [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass) 真折射采样；
音视频用系统 `MediaExtractor` + `MediaMuxer` 无损合并，不依赖 ffmpeg。

当前版本 **1.5.4**（versionCode 108）

> 非官方第三方工具，与哔哩哔哩（Bilibili）官方无任何关联。
> 请遵守平台用户协议与当地法律法规，不要传播未经授权的下载内容；视频版权归原作者与平台所有。

## 功能

- **解析**：BV 号 / av 号 / ep / ss / b23.tv 短链；直接粘贴带中文、emoji 的分享文案也能自动提取链接
- **剪贴板识别**：回到应用时自动识别剪贴板里的 B 站视频（链接、分享文案中的网址、BV/av 号），弹窗询问是否下载，点「下载」才填入并解析
- **范围**：普通视频、分 P、UP 主合集、番剧、影视（含「预告花絮」等分节）、课程（芝士 `ss` / `ep` / `season_id` / `ep_id`）；受 DRM 加密的内容会明确提示且不可下载
- **清晰度**：按接口返回的真实档位展示（8K / HDR / 4K / 1080P60 / 1080P+ …），「自动」档取账号可用最高，取不到自动降级
- **体积预览**：选择清晰度时每档下方显示预计文件大小（接口无 `size` 字段时按 `带宽 × 时长 / 8` 估算）；
  列表里每一集按各自时长估算；底部操作条显示已选总大小；切换「仅下载音频」按音轨重估；
  当前账号拿不到的档位标注「需登录 / 需大会员」
- **下载**：8 线程 Range 分段并发、多任务并行（默认 2）、实时进度 / 速度 / 剩余时间；支持断点续传（取消或失败后保留已下载数据，点「重试」从断点继续，启动时清理遗留缓存）
- **视频编码**：自动（优先 H.264）/ H.264 / H.265 / AV1；设置与解析页均可切换，体积预估随编码更新
- **下载内容**：视频+音频 / 仅视频（不下载音轨、不合并）/ 仅音频（`.m4a`）；设置与解析页均可切换
- **合并**：DASH 视频流 + 音频流 → 单个 mp4（`MediaExtractor` + `MediaMuxer` 无损转封装）；任务卡显示合并进度，结果直接写入下载目录（失败回退临时文件）；合并失败自动降级为分轨保存
- **登录**：扫码登录（只显示二维码，不加载网页）与一键登录（跳转 B 站官方登录页）两种方式，自动抓取并校验 Cookie
- **账号**：主页与设置页显示头像 + 昵称；可刷新账号信息、退出登录；头像会缓存到本地，离线或图片地址打不开时也能显示，加载失败自动回退默认头像
- **我的内容**：登录后可直接浏览并下载该账号的收藏夹（按文件夹分页查看）、稍后再看与观看历史（含番剧）；
  列表展示封面、时长、UP 主、播放量与观看进度，滑到底部自动加载更多，已失效视频置灰不可选；
  支持多选 / 全选，点「开始下载」先进入与链接解析相同的确认页（选清晰度、看预估大小、仅音频 / 弹幕、调整勾选），再次确认后才开始下载
- **下载管理**：全部 / 进行中 / 已完成；支持取消、重试、删除、清空已完成；已完成任务持久化，升级或重启后不丢失
- **弹幕**：可选保存为 `.xml` 或合成到视频内（默认合成）；不透明度 10%–100% 可调；显示区域 10% / 25% / 50% / 75% / 100%（默认 50%）；任务卡显示合成进度
- **保存位置**：`/sdcard/Download/bili-saver/`（相册与文件管理器可见），完成后可直接播放 / 分享
- **分享入口**：从 B 站 App「分享 → 其他 → bili-saver」可直接带入链接
- **自定义下载**：设置 → 下载 →「自定义下载」为通用下载器，可下载任意 http / https 直链；可选填文件名（留空按链接取名，只写名字自动补扩展名）；遇防盗链（HTTP 400 / 401 / 403）自动带来源站 Referer 重试；下载失败显示 HTTP 状态与原因（如 404 文件不存在、403 被拒绝访问）；与 B 站视频共用多线程、断点续传与后台通知，完成后可打开 / 分享 / 删除
- **一言 / Tips**：解析页底部随机展示一句话（右上角标「一言」并注明出处，右下「换一句」）；约三成概率显示本地使用 tips（右上角标「tips」）
- **导出日志**：设置页最底部「日志与反馈」可导出最近 24 小时运行日志（自动打包 zip，存 `Download/bili-saver/logs/`）；
  日志自动脱敏，不含 Cookie / SESSDATA / 账号昵称 / 视频标题与文件名，反馈 Issue 时直接附上即可
- **检查更新**：每次启动自动检查新版本（GitHub Releases 优先，失败时回退到备用更新服务器）；忽略过的版本不再自动弹出，
  设置页「检查更新」卡片可随时手动检查；下方可选「不再自动检查更新」与「仅不再接收小版本更新」（二级仅在一级开启时生效，
  开启后自动检查仅跳过小版本号（末位）增加的更新，如 1.5.1 → 1.5.2；中版本 / 大版本更新如 1.5.x → 1.6.x 照常提示）；
  手动「检查更新」不受这两个开关影响；发现新版本时弹窗显示更新说明，
  可「立即下载」（应用内下载并拉起系统安装，优先从更新服务器下载、失败再回退 GitHub）、「忽略此版本」或「稍后」；
  更新弹窗与剪贴板询问不会同时出现
- **启动动画**：冷启动时白底展示粉色电视矢量图标，首屏预热完成后箭头从电视内屏上沿露出尖端滑下、电视同步放大渐隐进入应用（从分享进入不播放）；播放期间预热其余两个页面，首次切页更流畅
- 下载过程持有 `PARTIAL_WAKE_LOCK`，息屏不断

## 登录

设置页点「扫码登录 / 一键登录」：

| 方式 | 实现 | 说明 |
|---|---|---|
| **一键登录** | 打开 B 站官方登录页（`passport.bilibili.com/h5-app/...`，`LoginActivity` 内嵌 WebView） | 手机号 + 短信验证码，或账号密码登录，登录完自动回填 |

- 抓取逻辑：`CookieManager` 读取 `www.bilibili.com` 与 `passport.bilibili.com` 的 Cookie，
  拼出 `SESSDATA / bili_jct / DedeUserID / DedeUserID__ckMd5 / sid`，再用 `nav` 接口校验，通过才写入

> 登录指在应用内走完 B 站官方登录页并自动回填，不是运营商 / 客户端免密授权。

## 界面

- Kotlin + Jetpack Compose 原生界面（Material 3 基础组件自绘），浅色粉 / 蓝 / 紫三色晕背景，白色卡片 18dp 圆角与柔和阴影
- **液态玻璃悬浮底栏**：直接移植 BiliNext 的 `BackdropLiquidDock` / `LiquidDockAnimation`，基于 Backdrop 2.0.2 真折射采样（Android 12+ 生效，低版本回退简化胶囊）：
  - 可见玻璃胶囊：64dp 高圆形胶囊、`#F9F8FE` 半透明底、玻璃折射与顶部高光描边；按压时整枚按 `1 + 16/宽 × press` 放大，整块泛白 6% + 选中项处柔光斑 12%
  - 选中块透镜：56dp 高圆形，`translateX` 跟随选中位置；按住时表面退淡、高光 / 投影 / 内阴影浮现，`press > 0.04` 开启红蓝色散；`scaleX spring(0.6, 250)` / `scaleY spring(0.7, 250)` 放大到 `78/56 ≈ 1.39×`，并按拖动速度做水滴拉伸
  - 透镜内是「强调色副本」：同一套三格图标文字全部染主色，按压时内部 1 → 1.2× 放大；隐藏副本只提供采样内容，可见图标只绘制一次（无重影）
  - 手势：位移 `spring(1, 1000)`、按压 `spring(1, 1000)`、高亮 `spring(0.5, 300)`；按下即蓄力并吸附到手指所在格、按住可直接拖动，松手按最近格落位并立即切页；页面横滑时选中块同步跟手
- **页面切换**：`AnimatedContent` 照 BiliNext 参数——入页整宽滑入 330ms + 140ms 淡入，出页反向滑出 1/12 宽 280ms + 150ms 淡出，只动 `transform` / `opacity`；下载页「全部 / 进行中 / 已完成」筛选切换时列表亦带左右滑动与淡入淡出
- 顶栏为常驻玻璃顶栏，标题居中；开始下载条、我的内容底栏同样玻璃化
- 页面主体支持左右滑动换页（跟手、边界橡皮筋）
- 应用图标：粉色电视 + 下载箭头矢量图形（透明背景，桌面只显示图形本身），由 SVG 路径直接绘制；512px 透明 PNG 回退

## 动效

- 页面切换按方向左右平移（见上）；弹层 / 选择器从底部升起并淡入
- 列表按卡片阶梯入场；任务卡只为新增项播放动画
- 微交互：勾选框、清晰度 chip、开关滑块、按钮 / 步进器按压缩放；分段控件选中滑块弹簧平移

## 安装

Releases 里的 APK 为 release 构建、由项目自有证书签名：`adb install -r` 或传到手机点安装。
首次从旧调试版切换过来时签名不同，需先卸载旧版再装。

## 构建

需要 **JDK 21**、**Android SDK**（platform `android-37.2` / build-tools 37.0.0）与 **Gradle 9.6.1**（AGP 9.5.3、Kotlin Compose 插件 2.5.0），也可用 Android Studio 直接打开 `android/`。

```bash
cd android
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
gradle :app:assembleDebug --no-daemon
```

产物：`android/app/build/outputs/apk/debug/app-debug.apk`（debug 构建，适合本地自测与二次开发）。

> 正式发布包使用独立签名，签名材料不随仓库分发；未配置签名时 `assembleRelease` 会直接失败，属预期行为。
> `local.properties` 的 `sdk.dir` 是机器相关路径，已被 `.gitignore` 排除；本地首次构建时添上即可，Android Studio 会自动生成。

## 工程结构

```
android/                       正式版（applicationId: com.evilflower.bilisave）
└── app/src/main/
    ├── java/com/evilflower/bilisave/
    │   ├── MainActivity.kt        Compose 入口、启动动画衔接、登录 / 分享 / 剪贴板回调
    │   ├── BiliSaverApp.kt        Application：Coil 图片加载器（带 UA / Referer）
    │   ├── AppState.kt            状态与业务编排（解析、任务、账号、我的内容、检查更新、弹层）
    │   ├── LoginActivity.java     一键登录：内嵌 B 站登录页并自动抓 Cookie
    │   ├── BiliApi.java           接口：view / pgc season / playurl / 清晰度 / 体积估算 / 弹幕 / 账号
    │   ├── Fetcher.java           多线程 Range 分段下载 + 分片拼接
    │   ├── Muxer.java             MediaExtractor + MediaMuxer 音视频合并
    │   ├── Burner.java            弹幕合成：MediaCodec + EGL/GLES 绘制弹幕并重编码
    │   ├── AppLog.java            本地运行日志（脱敏）+ 导出最近一天日志 zip
    │   ├── UpdateChecker.java     检查新版本（GitHub Releases 优先，失败回退备用更新服务器）
    │   ├── UpdateProvider.java    应用内更新安装包的内容 URI 提供器
    │   ├── AvatarCache.java       账号头像本地缓存（离线 / CDN 不通仍可显示）
    │   ├── Hitokoto.java          一言接口（随机句子，失败由前端本地句库兜底）
    │   ├── SplashView.java        启动动画：白底矢量电视 + 箭头下滑穿屏
    │   ├── DownloadManager.java   任务队列、并发、进度、持久化、导出到系统下载目录
    │   ├── DownloadService.java   前台下载服务与通知
    │   ├── data/Models.kt         JSON 解析与界面模型、格式化工具
    │   └── ui/
    │       ├── AppRoot.kt         根布局：玻璃背景、三页 AnimatedContent、底栏、弹层
    │       ├── ParseScreen.kt     解析页（链接、结果、清晰度、编码 / 内容 / 弹幕、我的内容）
    │       ├── TasksScreen.kt     下载页（筛选、任务卡、进度）
    │       ├── SettingsScreen.kt  设置页（下载 / 账号 / 检查更新 / 关于）
    │       ├── SecondaryScreens.kt 关于、我的内容、自定义下载
    │       ├── Dialogs.kt         Toast、确认框、剪贴板询问、更新弹窗
    │       ├── Components.kt      通用组件（卡片、按钮、开关、分段、步进器…）
    │       ├── Changelog.kt       更新日志数据
    │       ├── theme/             配色、字体、玻璃渐变背景、矢量图标
    │       └── glass/             Backdrop 液态玻璃底栏（Glass.kt、LiquidDockAnimation.kt）
    ├── assets/
    │   └── gh-avatar.png          关于页占位头像
    └── res/                       图标与资源

compose/                       实验分支（applicationId: com.evilflower.bilisave.cmp）
                               仅用于验证 Compose + GPU 模糊的液态玻璃底栏，功能未与正式版同步
                               Kotlin 2.3.0 / Compose 1.10.0 / Cloudy 0.6.1

CHANGELOG.md                   更新日志（与 App 内一致）
LICENSE                        MIT
```

## 接口与网络

- 请求 B 站接口时按浏览器指纹发请求头（`User-Agent` + `Referer` + `Origin` + `Sec-Fetch-*` + `sec-ch-ua*`）；
  实测带 `Referer` 却不带 `Origin` / `Sec-Fetch-*` 会被 WAF 以 412 拦截
- 播放地址走 `x/player/playurl`（普通视频）与 `pgc/player/web/playurl`（番剧 / 影视），`fnval=4048&fourk=1` 取 DASH 流
- 清晰度列表读接口返回的 `accept_quality` / `accept_description`，不写死
- 体积估算复用同一套选流规则（最高可用档、同档优先 AVC、配最高码率音轨），估算值 ≈ 实际下载大小

## 反馈

遇到解析失败、下载异常或界面问题，欢迎到 [GitHub Issues](https://github.com/evil-flower/bili-saver/issues/new?template=bug_report.yml) 反馈。
可在 App「设置 → 日志与反馈」导出最近 24 小时诊断日志（ZIP，已自动脱敏，不含 Cookie / 账号信息），直接附在 Issue 里即可。

## 已知限制

- 合并依赖系统 `MediaExtractor` 读 fMP4，Android 8 以下可能失败；失败自动降级为「视频 + 音频分轨保存」
- 音频统一取 `dash.audio` 里码率最高的一条，杜比全景声 / Hi-Res 未单独适配
- 不支持互动视频、直播、付费课程
- 未登录只能 480P，1080P 需要登录，更高档位需要大会员
- 自签名 release 构建（非应用商店分发）

## 开源协议

- 本项目以 **MIT** 协议开源，全文见 [`LICENSE`](LICENSE)。
- 使用 Jetpack Compose / Material 3、AndroidX Core 与 Activity、Kotlin Coroutines、Coil 3（图片）、OkHttp、[Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)（液态玻璃折射）等第三方库（均为 Apache-2.0），各遵循其原协议。
- 第三方许可证声明见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。
- `compose/` 分支使用 AndroidX / Jetpack Compose、[Cloudy](https://github.com/skydoves/Cloudy)（Apache-2.0）等第三方库，各遵循其原协议。

## 声明

- 本项目为非官方第三方工具，与哔哩哔哩（Bilibili）官方无任何关联。
- 请遵守平台用户协议与相关法律法规，不要传播未经授权的下载内容；视频版权归原作者与平台所有。
- 本软件仅提供下载工具，不存储、不传播任何视频；所有下载内容请在 24 小时内删除，长期观看请前往官方渠道。
- 请遵守平台用户协议与当地法律法规，因使用本软件产生的一切后果由使用者自行承担。

应用内「设置 → 关于」有同样的声明页面与开源地址。
