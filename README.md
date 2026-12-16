# bili-saver

开源的安卓 B 站（哔哩哔哩）视频下载器：原生 APK，纯 Java + WebView 界面，**零 Gradle 第三方依赖**，
音视频用系统 `MediaExtractor` + `MediaMuxer` 无损合并，不依赖 ffmpeg。

当前版本 **1.1.0**（versionCode 8）

> 非官方第三方工具，与哔哩哔哩（Bilibili）官方无任何关联。
> 请遵守平台用户协议与当地法律法规，不要传播未经授权的下载内容；视频版权归原作者与平台所有。

## 功能

- **解析**：BV 号 / av 号 / ep / ss / b23.tv 短链；直接粘贴带中文、emoji 的分享文案也能自动提取链接
- **范围**：普通视频、分 P、UP 主合集、番剧、影视（含「预告花絮」等分节）
- **清晰度**：按接口返回的真实档位展示（8K / HDR / 4K / 1080P60 / 1080P+ …），「自动」档取账号可用最高，取不到自动降级
- **体积预览**：选择清晰度时每档下方显示预计文件大小（接口无 `size` 字段时按 `带宽 × 时长 / 8` 估算）；
  列表里每一集按各自时长估算；底部操作条显示已选总大小；切换「仅下载音频」按音轨重估；
  当前账号拿不到的档位标注「需登录 / 需大会员」
- **下载**：8 线程 Range 分段并发、多任务并行（默认 2）、实时进度 / 速度 / 剩余时间
- **合并**：DASH 视频流 + 音频流 → 单个 mp4（`MediaExtractor` + `MediaMuxer` 无损转封装）；合并失败自动降级为分轨保存
- **仅音频**：直接导出 `.m4a`
- **登录**：扫码登录（只显示二维码，不加载网页）与一键登录（跳转 B 站官方登录页）两种方式，自动抓取并校验 Cookie；
  支持手动填写 Cookie（星号遮挡，录屏 / 截图不泄露）
- **账号**：主页与设置页显示头像 + 昵称；可刷新账号信息、退出登录
- **下载管理**：全部 / 进行中 / 已完成；支持取消、重试、删除、清空已完成；已完成任务持久化，升级或重启后不丢失
- **弹幕**：可选随视频保存 `.xml`
- **保存位置**：`/sdcard/Download/bili-saver/`（相册与文件管理器可见），完成后可直接播放 / 分享
- **分享入口**：从 B 站 App「分享 → 其他 → bili-saver」可直接带入链接
- **导出日志**：设置页最底部「日志与反馈」可导出最近 24 小时运行日志（自动打包 zip，存 `Download/bili-saver/logs/`）；
  日志自动脱敏，不含 Cookie / SESSDATA / 账号昵称 / 视频标题与文件名，反馈 Issue 时直接附上即可
- 下载过程持有 `PARTIAL_WAKE_LOCK`，息屏不断

## 登录

设置页点「扫码登录 / 一键登录」：

| 方式 | 实现 | 说明 |
|---|---|---|
| **一键登录** | 打开 B 站官方登录页（`passport.bilibili.com/h5-app/...`） | 手机号 + 短信验证码，或账号密码登录，登录完自动回填 |
| **扫码登录** | 调 `x/passport-login/web/qrcode/generate` 自己渲染二维码 | 面板里**只有二维码**，不加载网页；轮询 `poll` 接口，扫码确认后自动登录 |

- 二维码由内置 `qrcodejs`（MIT，19 KB）本地渲染，不联网取图，`qrcode_key` 不外泄给第三方
- 抓取逻辑：`CookieManager` 读取 `www.bilibili.com` 与 `passport.bilibili.com` 的 Cookie，
  拼出 `SESSDATA / bili_jct / DedeUserID / DedeUserID__ckMd5 / sid`，再用 `nav` 接口校验，通过才写入
- 手动填 Cookie 的入口在「高级」里，粘贴后自动校验，输入框用星号遮挡

> 「一键登录」指在应用内走完官方登录页并自动回填，不是运营商 / 客户端免密授权。

## 界面

- iOS 26 液态玻璃风格 + miuix 留白版式，全部用 HTML / CSS / 原生 DOM 实现，不引入前端框架
- **悬浮玻璃底栏**：`backdrop-filter` 模糊背后的滚动内容 + 半透明白渐变 + 1px 渐变描边 + 弥散阴影
- 选中滑块由 JS 逐帧驱动（不用 CSS transition）：
  - 拖拽 / 翻页时一阶低通黏滞跟随，不过冲；松手用接近临界阻尼的软弹簧吸附最近一格，动画收敛后才切页
  - 快速甩动带初速度惯性，可跨格
  - 形变：运动方向后缘拖尾拉长（68% / 32% 非对称）、纵向收细保持体积守恒、内部高光随速度反向滞后
  - 滑块盖住某个 Tab 多少，它的图标与文字就按比例从灰插值到主色
  - 长按 160ms 进入拖拽；滑块移动时整条底栏轻微胀大、停稳收回（单次起落）
- 顶栏为常驻半模糊玻璃，标题居中；开始下载条、关于页顶栏同样玻璃化
- 页面主体支持左右滑动换页（跟手、边界橡皮筋）
- 背景三处粉 / 蓝 / 紫色晕，白色卡片 18px 圆角 + 双层柔和阴影
- 应用图标：自绘粉色渐变 + 白色下载箭头，adaptive icon（矢量前景）+ 512px PNG 回退

## 动效

所有交互都有过渡，统一用非线性缓动：

| 变量 | 曲线 | 用途 |
|---|---|---|
| `--ease-out` | `cubic-bezier(.22,.9,.24,1)` | 元素进场，快起慢收 |
| `--ease-io` | `cubic-bezier(.5,0,.2,1)` | 元素退场 |
| `--spring` | `cubic-bezier(.34,1.45,.5,1)` | 回弹，用于开关 / 按压 |
| `--springy` | `cubic-bezier(.26,1.32,.44,1)` | 弹层升起 |

- 页面切换按方向左右平移；弹层从底部升起、关闭原路返回（`openOverlay / closeOverlay`）
- 关于页右进右出；操作条从底栏方向弹起
- 列表按卡片 45ms 阶梯入场（最多延迟 6 个）；任务卡只为新增项播放动画
- 微交互：勾选框 `cbPop`、清晰度 chip `chipPop`、开关滑块位移 + 按压拉伸、按钮 / 步进器 / 返回按压缩放

## 安装

Releases 里的 APK 为 release 构建、由项目自有证书签名：`adb install -r` 或传到手机点安装。
首次从旧调试版切换过来时签名不同，需先卸载旧版再装。

## 构建

需要 **JDK 21**、**Android SDK**（platform 34+、build-tools）与 **Gradle 8.12**，也可用 Android Studio 直接打开 `android/`。

```bash
cd android
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
gradle :app:assembleRelease --no-daemon
```

产物：`android/app/build/outputs/apk/release/app-release.apk`

> `local.properties` 的 `sdk.dir` 是机器相关路径，已被 `.gitignore` 排除；本地首次构建时添上即可，Android Studio 会自动生成。

### 签名配置

正式包用自有 keystore 签名，签名材料不入库：

1. 生成密钥（一次即可，妥善备份）：
   ```bash
   keytool -genkeypair -v -keystore bili-saver-release.jks -storetype PKCS12 \
     -alias bilisave -keyalg RSA -keysize 2048 -validity 10000 \
     -dname "CN=your-name, O=bili-saver, C=CN"
   ```
2. 将配置文件保存在仓库外。默认读取 `%LOCALAPPDATA%\bili-saver\keystore.properties`；
   也可通过环境变量 `BILI_SAVER_SIGNING_PROPERTIES` 指定其他外部路径。在该文件中填写：
   ```properties
   storeFile=C:/path/to/bili-saver-release.jks
   storePassword=你的keystore密码
   keyAlias=bilisave
   keyPassword=你的密钥密码
   ```
3. `*.jks` / `*.keystore` / `keystore.properties` 均已在 `.gitignore` 中排除，**不要提交**；
   缺少有效配置或 keystore 时，release 构建会失败，不会回退为 debug 签名。
4. 校验签名：`apksigner verify --print-certs app-release.apk`

## 工程结构

```
android/                       正式版（applicationId: com.evilflower.bilisave）
└── app/src/main/
    ├── java/com/evilflower/bilisave/
    │   ├── MainActivity.java      WebView + JS 桥（Native.* 方法）
    │   ├── LoginActivity.java     一键登录：内嵌 B 站登录页并自动抓 Cookie
    │   ├── BiliApi.java           接口：view / pgc season / playurl / 清晰度 / 体积估算 / 弹幕 / 账号
    │   ├── Fetcher.java           多线程 Range 分段下载 + 分片拼接
    │   ├── Muxer.java             MediaExtractor + MediaMuxer 音视频合并
    │   ├── AppLog.java            本地运行日志（脱敏）+ 导出最近一天日志 zip
    │   └── DownloadManager.java   任务队列、并发、进度、持久化、导出到系统下载目录
    ├── assets/
    │   ├── index.html             全部 UI（单页应用，含浏览器预览 mock）
    │   └── qrcode.min.js          二维码渲染库（qrcodejs, MIT）
    └── res/                       图标与资源

compose/                       实验分支（applicationId: com.evilflower.bilisave.cmp）
                               仅用于验证 Compose + GPU 模糊的液态玻璃底栏，功能未与正式版同步
                               Kotlin 2.3.0 / Compose 1.10.0 / Cloudy 0.6.1

release.py                     本地发版脚本
CHANGELOG.md                   更新日志（与 App 内一致）
LICENSE                        MIT
```

## 接口与网络

- 请求 B 站接口时按浏览器指纹发请求头（`User-Agent` + `Referer` + `Origin` + `Sec-Fetch-*` + `sec-ch-ua*`）；
  实测带 `Referer` 却不带 `Origin` / `Sec-Fetch-*` 会被 WAF 以 412 拦截
- 播放地址走 `x/player/playurl`（普通视频）与 `pgc/player/web/playurl`（番剧 / 影视），`fnval=4048&fourk=1` 取 DASH 流
- 清晰度列表读接口返回的 `accept_quality` / `accept_description`，不写死
- 体积估算复用同一套选流规则（最高可用档、同档优先 AVC、配最高码率音轨），估算值 ≈ 实际下载大小

## 发版与版本存档

```bash
python release.py
```

自动完成：读版本号 → `assembleRelease`（用本地 keystore 签名）→ APK 归档到 `versions/` 与桌面 `bili-saver-版本存档/` →
更新存档里的 `版本说明.md` → 刷新桌面 `bili-saver.apk` → git 提交并打 `v{版本号}` 标签。

发版只需改两处：

1. `android/app/build.gradle` → `versionCode` +1、`versionName` 改新号
2. `android/app/src/main/assets/index.html` → `CHANGELOG` 数组最前面加一条

运行时版本号由 `PackageManager` 读取，界面不写死。

### 内部开发版（先验收、后定版号）

改动先出**内部开发版**给人验收，验收通过后才并入正式版本号：

```bash
python dev.py                  # 构建下一个内部开发版 dev.0.N（0.1 起单调递增）
python dev.py --dry-run        # 只看将写入的号，不构建
python dev.py --promote 1.1.0  # 验收通过：写入正式版号并执行 release.py 归档 / 打 tag
```

- 开发版 `versionName` 为 `dev.0.N`（界面显示「开发版 0.N」），**不是** SemVer 版本号：
  不写更新日志、不打 tag、不进正式存档、不改 README 的版本号
- 包名不变，`adb install -r` 可直接覆盖已装版本并保留数据
- `versionCode` 与正式版共用同一条递增序列，每构建一次 +1；转正时取下一个号
- 验收通过后按兼容性判定正式版本号：新增功能 → MINOR，修缺陷 → PATCH，破坏性变更 → MAJOR

## 反馈与诊断日志

- 遇到解析失败、下载异常或界面问题：设置页最底部「日志与反馈」→ **导出最近一天的日志（ZIP）**
- 只导出最近 24 小时的应用运行日志 + 应用版本 / 设备型号 / 系统版本，打包到 `Download/bili-saver/logs/bili-saver-logs-YYYYMMDD-HHMMSS.zip`
- 导出前会再次自动脱敏：链接查询参数、Cookie / SESSDATA / token 等键值、长令牌串、账号昵称与头像都不会出现在日志里
- 到 GitHub Issues 选择「🐛 缺陷反馈」，把 zip 直接拖进「诊断日志」一栏即可

## 已知限制

- 合并依赖系统 `MediaExtractor` 读 fMP4，Android 8 以下可能失败；失败自动降级为「视频 + 音频分轨保存」
- 音频统一取 `dash.audio` 里码率最高的一条，杜比全景声 / Hi-Res 未单独适配
- 不支持互动视频、直播、付费课程
- 未登录只能 480P，1080P 需要登录，更高档位需要大会员
- 自签名 release 构建（非应用商店分发）

## 开源协议

- 本项目以 **MIT** 协议开源，全文见 [`LICENSE`](LICENSE)。
- 内置 `qrcode.min.js` 来自 [qrcodejs](https://github.com/davidshimjs/qrcodejs)（MIT），仅用于本地渲染登录二维码。
- 第三方许可证声明见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。
- `compose/` 分支使用 AndroidX / Jetpack Compose、[Cloudy](https://github.com/skydoves/Cloudy)（Apache-2.0）等第三方库，各遵循其原协议。

## 声明

- 本项目为非官方第三方工具，与哔哩哔哩（Bilibili）官方无任何关联。
- 请遵守平台用户协议与相关法律法规，不要传播未经授权的下载内容；视频版权归原作者与平台所有。
- 本软件仅提供下载工具，不存储、不传播任何视频；所有下载内容请在 24 小时内删除，长期观看请前往官方渠道。
- 请遵守平台用户协议与当地法律法规，因使用本软件产生的一切后果由使用者自行承担。

应用内「设置 → 关于」有同样的声明页面与开源地址。
