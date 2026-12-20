# 轻聊 Android 0.5.0 — 稳定性与界面整改

- versionCode 27 / versionName 0.5.0；minSdk 26，targetSdk 35，compileSdk 35
- 签名：Android debug key（开发测试包，可侧载）

## 0.5.0 修复与改进

- 修复：从聊天页返回时 `ChatNet.close()` 在主线程 `evictAll()` 触发 `NetworkOnMainThreadException` 闪退；返回可靠回首页
- 修复：0.4.0「我的好友码」每点一次都新建一个同名好友房；0.5 只建一次并长期复用，历史重复好友房自动清理
- 修复：历史消息不再累计未读（使用消息 ID 去重/时间保护，历史仅回填预览）
- 新增：会话搜索、全部/未读/房间筛选、置顶、归档、免打扰、删除会话
- 新增：好友通讯录搜索、备注、置顶、免打扰、删除好友
- 新增：我的页统计（好友/未读/归档）、全部标为已读、归档查看、清理本地会话
- 界面：UiKit 统一暖色/夜间配色、彩色首字头像、统一徽标、细分隔线列表、底部图标导航
- 聊天页：房间头像、已读仅在可见且接近底部时标记
- 服务端（Cloudflare Worker）零改动


## 本次产物

- 文件：`qingliao-android-0.5.0-debug-563dad5.apk`（29,235,019 字节）
- SHA-256：`0c746434ec0a437e01536caaa9f074e0ca06595d3e2a5f8c562c2ab90a0f9680`
- 源码提交：`563dad54`（feat/android-0.5.0 → main）
- 签名：Android Debug（新仓库无 release keystore secrets）
- 构建：GitHub Actions `Android release APK` run 50666593628（workflow_dispatch, ref feat/android-0.5.0）→ success
