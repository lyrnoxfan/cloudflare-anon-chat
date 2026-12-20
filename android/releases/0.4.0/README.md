# 轻聊 Android 0.4.0 — 开发测试版（debug 签名）

- versionCode 26 / versionName 0.4.0；minSdk 26（Android 8.0+），targetSdk 35，compileSdk 35
- ABI：`arm64-v8a`、`x86_64`
- 附件：`qingliao-android-0.4.0-debug-<sha>.apk`、`SHA256SUMS.txt`、`signature.txt`、`apk-manifest.txt`
- 签名：Android debug key（测试签名，可侧载，不是 Play 发布包）。
  新仓库没有原仓库的 release keystore secrets；在 Settings → Secrets 配好
  `QINGLIAO_RELEASE_KEYSTORE_B64` / `QINGLIAO_RELEASE_STORE_PASSWORD` 后可改用
  `qingliao-android-sign-polish.yml` 出正式签名包。
- 构建：`.github/workflows/android-release.yml`（workflow_dispatch）→ `./gradlew assembleDebug`

## 0.4.0 更新

- Telegram 式三 Tab 首页：聊天（会话列表）/ 联系人（好友通讯录）/ 我的
- 好友通讯录、`QLF1.` 好友码、好友会话（底层私人房间，授权过期自动续）
- 会话列表：公共大厅置顶，好友与私房按时间排序，摘要 / 时间 / 未读徽标
- 服务端（Cloudflare Worker）零改动，接口不变

## 本次产物

- 文件：`qingliao-android-0.4.0-debug-da8efb7.apk`（29,218,635 字节）
- SHA-256：`e1f403cf4773133fde9983f4d39698550569790209908a634e7ca2588987301d`
- 源码提交：`da8efb7bfd0562f4ba5590e4f24264abe9a8e685`
- 签名：Android Debug，证书 SHA-256 `8c7e469ca07012c7e401eba1ae59d1610dbaafce793395007718dab583e29ab4`
- 构建：GitHub Actions `Android release APK` run 50664379321（workflow_dispatch, ref main）
