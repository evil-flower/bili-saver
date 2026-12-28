# Third-party notices

bili-saver 使用以下第三方组件（均通过 Gradle 依赖引入，遵循各自许可证）：

| 组件 | 坐标 / 项目 | 许可证 |
|---|---|---|
| Jetpack Compose（UI / Foundation / Material 3 / Runtime / Animation） | `androidx.compose.*`，Compose BOM 2026.12.00 | Apache License 2.0 |
| AndroidX Core KTX | `androidx.core:core-ktx` | Apache License 2.0 |
| AndroidX Activity Compose | `androidx.activity:activity-compose` | Apache License 2.0 |
| Kotlin Coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-android` | Apache License 2.0 |
| Backdrop（Android Liquid Glass） | `io.github.kyant0:backdrop` 2.0.2，https://github.com/Kyant0/AndroidLiquidGlass | Apache License 2.0 |
| Coil 3 | `io.coil-kt.coil3:coil-compose` / `coil-network-okhttp` | Apache License 2.0 |
| OkHttp | `com.squareup.okhttp3`（经 Coil 网络层引入） | Apache License 2.0 |
| ZXing core | `com.google.zxing:core` 3.5.3（本地渲染登录二维码） | Apache License 2.0 |

各库的完整许可证文本可在其项目仓库或 Maven 制品中查阅：

- Apache License 2.0: http://www.apache.org/licenses/LICENSE-2.0

`compose/` 实验分支另使用 Cloudy（Apache-2.0，https://github.com/skydoves/Cloudy）。
