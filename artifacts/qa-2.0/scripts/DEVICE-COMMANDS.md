# 设备操作命令卡（后续执行轮使用）

> 本文件只给命令模板，当前准备轮**未执行**任何手机操作。设备代号、包名固定：`com.lyrnox.qingliao`。
> `android_shell` 每条命令需用户原生确认、单次超时 ≤60 秒、非交互；长流程拆条执行。宿主有 `adb` 时可用等价 adb 命令或 `scripts/qa_adb_helpers.sh`。

## 0. 环境与安装

| 目的 | android_shell / adb 命令 |
| --- | --- |
| 检查设备 | `getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.version.sdk; wm size; wm density` |
| 准备落盘目录 | `mkdir -p /sdcard/Download/DSH-Go/qa-2.0/raw` |
| 安装/覆盖安装 | `pm install -r /sdcard/Download/DSH-Go/qa-2.0/<apk>`（权限不足时用宿主 `adb install -r <apk>`） |
| 降级安装（F3） | `pm install -r -d /sdcard/Download/DSH-Go/qa-2.0/<1.3.3.apk>` |
| 查看版本 | `dumpsys package com.lyrnox.qingliao \| grep -E "versionName\|versionCode\|lastUpdateTime"` |
| 清除应用数据（A1 用） | `pm clear com.lyrnox.qingliao`（**会清空本地数据**，确认是测试设备后再执行） |
| 卸载 | `pm uninstall com.lyrnox.qingliao` |
| 冷启动 | `monkey -p com.lyrnox.qingliao -c android.intent.category.LAUNCHER 1` |
| 进程检查 | `pidof com.lyrnox.qingliao`（无输出即进程不存在；旧设备可用 `ps -A \| grep qingliao`） |

- 宿主 adb 等价：`adb install -r <apk>`、`adb -s <serial> shell ...`。
- 若后续执行环境有 adb：`scripts/qa_adb_helpers.sh preflight / meta / install / launch / ...`。

## 1. 截图 / 录屏 / 日志

| 目的 | 命令 |
| --- | --- |
| 截图落盘 | `screencap -p /sdcard/Download/DSH-Go/qa-2.0/raw/A1-01.png` |
| 宿主 adb 直接取图 | `adb exec-out screencap -p > /root/workspace/qingliao-android/artifacts/qa-2.0/runs/<run>/screenshots/<规范名>.png` |
| 开始录屏（≤50s，适配 android_shell 60s 限制） | `screenrecord --time-limit 50 --bit-rate 4000000 /sdcard/Download/DSH-Go/qa-2.0/raw/D1-01.mp4` |
| 清 logcat | `logcat -c` |
| 导出 logcat | `logcat -d -v threadtime -t 2000 > /sdcard/Download/DSH-Go/qa-2.0/raw/A1-logcat.txt` |
| 只查崩溃/ANR | `logcat -d -v threadtime \| grep -E "FATAL EXCEPTION\|ANR in com.lyrnox"` |
| 导出后拉回工作区（proot） | `cp /sdcard/Download/DSH-Go/qa-2.0/raw/<file> /root/workspace/qingliao-android/artifacts/qa-2.0/runs/<run>/...` 再用 `qa_evidence.py ingest` 规范命名登记 |
| 录屏拉回 | 同上；超过 50 秒的流程分多段录，命名加序号/slug 区分 |

> 若 `logcat` 在 Shizuku 模式下无权限：改用宿主 `adb logcat -d`；仍不可得时在备注注明，相关用例的日志项记 `Blocked`，不得用推测替代。

## 2. 系统状态切换

| 目的 | 命令 | 恢复 |
| --- | --- | --- |
| 锁定竖屏 | `settings put system accelerometer_rotation 0; settings put system user_rotation 0` | `settings put system accelerometer_rotation 1` |
| 锁定横屏 | `settings put system accelerometer_rotation 0; settings put system user_rotation 1`（部分设备 `cmd window user-rotation lock 1`） | `cmd window user-rotation free` 或恢复自动旋转 |
| 自动旋转开/关 | `settings put system accelerometer_rotation 1` / `0` | 测完恢复原值 |
| 深色/浅色/跟随系统 | `cmd uimode night yes` / `no` / `auto`；查询 `cmd uimode night` | `cmd uimode night auto` 或原值 |
| 飞行模式开/关 | `cmd connectivity airplane-mode enable` / `disable`（Android 11+；查询 `cmd connectivity airplane-mode`） | 关闭 |
| 飞行模式（旧系统兜底） | `settings put global airplane_mode_on 1; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true`（关：`0` / `false`） | 关闭 |
| 字体缩放 | `settings put system font_scale 2.0` / `1.0`；查询 `settings get system font_scale` | `1.0` |
| 宽屏模拟（临时改密度） | `wm density`（先记原值）→ `wm density 280`；`width_dp = 长边像素 ÷ (density ÷ 160)` | `wm density reset` |
| 宽屏模拟（改尺寸，可选） | `wm size`（先记原值）→ `wm size <W>x<H>` | `wm size reset` |

- 手机实际横屏宽度可能已 ≥840dp（例：1080×2400、density 420 → 长边 2400÷2.625≈914dp），先旋转横屏再看是否进入双栏，避免不必要地改密度。
- 修改密度/尺寸属于模拟，证据备注必须注明“模拟宽屏，非 D4 真机”；RC 门槛的 E2 仍需 D4 真机证据。
- 系统设置界面属敏感区域：优先用上述 shell 命令；命令不可用时由用户手动在系统界面操作，不在系统设置页做自动点击。
- 若 `android_shell` 无 `WRITE_SECURE_SETTINGS` 权限（命令返回权限错误）：改用 MCP `mcp__phone__intent` 打开对应设置页并请用户手动切换，或宿主 adb 执行；记录实际操作方式。

## 3. 杀进程与后台

| 目的 | 命令 | 说明 |
| --- | --- | --- |
| 强制停止（A2 冷启动） | `am force-stop com.lyrnox.qingliao` | 结束进程并移除任务；再次启动从桌面/`monkey` 进入 |
| 系统回收模拟（D5） | 先按 Home 退后台 → `am kill com.lyrnox.qingliao` → `pidof com.lyrnox.qingliao` | `am kill` 只杀后台进程；pid 仍存在时如实记录，不伪造 |
| 划掉任务（D5 第 6 步） | 打开最近任务，上滑划掉应用；再用 `monkey` 启动 | 或 `am force-stop` 近似，但优先真实划掉 |
| 检查进程 | `pidof com.lyrnox.qingliao` | 空输出=已退出 |

## 4. 深链

```sh
# 方式 1：普通 VIEW（可能弹应用选择器，选择轻聊）
am start -a android.intent.action.VIEW -d "https://chat.lyrnox.com/?room=ROOM_ID"

# 方式 2：显式指向 MainActivity（若 2.0 仍为 .MainActivity；组件名以最终实现为准）
am start -n com.lyrnox.qingliao/.MainActivity -a android.intent.action.VIEW -d "https://chat.lyrnox.com/?room=ROOM_ID"
```

- MCP 也可用 `mcp__phone__open(url="https://chat.lyrnox.com/?room=ROOM_ID")`。
- 未登录深链测试：先在应用内退出/切换身份到欢迎页，再执行深链命令。
- 非法参数：`?room=bad!id`、`?room=`（空）、`?foo=bar` 应被忽略或按契约处理。

## 5. SharedPreferences 核对（仅 debuggable 构建）

```sh
# 列出文件
run-as com.lyrnox.qingliao ls -l shared_prefs
# 备份/导出旧数据（内部敏感，导出后放 runs/<run>/notes 并登记）
run-as com.lyrnox.qingliao cat shared_prefs/qingliao_conversations.xml > /sdcard/Download/DSH-Go/qa-2.0/raw/F1-legacy-conversations.xml
run-as com.lyrnox.qingliao cat shared_prefs/qingliao_app.xml > /sdcard/Download/DSH-Go/qa-2.0/raw/F1-app-prefs.xml
run-as com.lyrnox.qingliao cat shared_prefs/qingliao_auth.xml > /sdcard/Download/DSH-Go/qa-2.0/raw/F1-auth.xml
```

- 仅 debug 构建可用；release 包 `run-as` 失败时以界面核对为主，并在备注写明“无法直接核对 prefs”。
- 导出文件含 cookie/口令/好友码，**只作内部证据**；不要 cat 到聊天/报告，不要外发。
- 迁移核对点：`qingliao_conversations.xml` 仍存在且 `state` 未删改；`qingliao_app.xml` 中 `legacy_migration_state=DONE`、`theme_mode`、`nickname`、`identity`、`own_friend_code` 等；`qingliao_auth.xml` 的 cookie 仍在。
- 模拟 F2 损坏 JSON：先备份原文件到 `raw/`，再在设备上写回截断 JSON（例如用 `run-as` 写临时文件再 `cp` 到 `shared_prefs/`，或 `sed`）；操作前确认包名与路径，测完恢复备份。

## 6. 测试夹具（后续执行轮在设备上生成）

```sh
mkdir -p /sdcard/Download/DSH-Go/qa-2.0/fixtures
# 51 MiB 普通文件
dd if=/dev/zero of=/sdcard/Download/DSH-Go/qa-2.0/fixtures/file_51m.bin bs=1M count=51
# 11 MiB 文件（扩展名 .png；若图库不识别，改用设备中真实 >10MiB 照片或记 Blocked）
dd if=/dev/zero of=/sdcard/Download/DSH-Go/qa-2.0/fixtures/img_11m.png bs=1M count=11
# 101 MiB 文件（扩展名 .mp4；若选择器不识别，用真实 >100MiB 视频或记 Blocked）
dd if=/dev/zero of=/sdcard/Download/DSH-Go/qa-2.0/fixtures/video_101m.mp4 bs=1M count=101
# 普通小文件（文本）
printf 'qingliao qa file fixture\n' > /sdcard/Download/DSH-Go/qa-2.0/fixtures/file_ok.txt
```

- 小图/短视频优先用设备相册现有照片与相机拍摄的 5–15 秒 MP4；纯色零字节文件可能被系统选择器过滤。
- 51 MiB/101 MiB 文件只用于超限拦截验证，测完删除释放空间。

## 7. 文本输入辅助

- `mcp__phone__type` 对密码/验证码输入框默认拒绝；遇到口令输入框时用 `mcp__phone__handoff` 请用户输入，或在焦点已就位时用 `android_shell input text <ASCII口令>`（仅 ASCII、无空格）。
- 长文本（4000/4001 字符）先写入剪贴板再粘贴：`mcp__phone__clipboard(set="...")`；生成可用 `python3 -c "print('字'*4000)"` 复制到剪贴板。
- 测试昵称/房间名使用固定测试值（如 `验收甲`、`验收房间A`），避免使用真实个人信息。

## 8. 证据回传与登记（proot）

```bash
cd /root/workspace/qingliao-android/artifacts/qa-2.0
# 示例：把设备 raw 截图登记为规范证据
python3 scripts/qa_evidence.py ingest --run-id rc1-20261221 --case A1 --device D2 \
  --seq 1 --slug welcome-empty --type screenshot \
  --src /sdcard/Download/DSH-Go/qa-2.0/raw/A1-01.png
```

- `ingest` 会复制到 `runs/<run>/screenshots/` 并改成规范名、记录 SHA-256；设备 raw 目录可保留作原始备份。
- 所有证据登记完后执行 `hash`、`validate`、`summary`（见 [EVIDENCE-NAMING.md](../EVIDENCE-NAMING.md) §4）。
