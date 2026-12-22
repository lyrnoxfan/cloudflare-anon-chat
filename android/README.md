# 轻聊 Android

轻聊的原生 Android 客户端，使用 Kotlin + Jetpack Compose（Material 3）与单 Activity 架构，不是 WebView 壳。

- 最低系统：Android 8.0（API 26）
- 目标 SDK：35
- 包名：`com.lyrnox.qingliao`
- 当前版本：2.0.6（versionCode 206）

## 构建

需要 JDK 17、Android SDK Platform 35 与 Build-Tools 35.0.0。

```bash
./gradlew :app:assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

常用检查：

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

发布构建需要配置 `QINGLIAO_RELEASE_STORE_FILE`、`QINGLIAO_RELEASE_STORE_PASSWORD`、`QINGLIAO_RELEASE_KEY_ALIAS`、`QINGLIAO_RELEASE_KEY_PASSWORD` 与 `QINGLIAO_RELEASE_CERT_SHA256`，详见 `app/build.gradle.kts` 与 `.github/workflows/android-release.yml`。

## 代码结构

```text
app/src/main/java/com/lyrnox/qingliao/
├── core/       # 网络、WebSocket 状态机、Room、加密存储、主题与基础组件
├── data/       # Repository 与领域模型
├── feature/    # auth / chat / contacts / home / media / call / settings
├── ui/         # AppShell、导航与路由
├── MainActivity.kt
└── QingliaoApplication.kt
```

更多项目说明见仓库根目录的 [README](../README.md) 与 [架构说明](../docs/ARCHITECTURE.md)。
