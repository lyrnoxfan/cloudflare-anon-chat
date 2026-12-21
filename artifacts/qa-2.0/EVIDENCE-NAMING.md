# 轻聊 Android 2.0 · 证据命名与归档规范（T11）

## 1. 目录结构

所有真机验收产物只写入 `artifacts/qa-2.0/**`：

```text
artifacts/qa-2.0/
├── README.md                  # 导航与使用顺序
├── PREP-REPORT.md             # 准备结果报告（当前状态：仅准备）
├── WALKTHROUGH.md             # 详细走查脚本
├── CHECKLIST.md               # 验收检查表
├── EVIDENCE-NAMING.md         # 本文件
├── templates/
│   ├── results.csv            # 34 条用例结果模板（全部 NotRun）
│   ├── defect.md              # 缺陷记录模板
│   └── signoff.md             # 签署模板
├── scripts/
│   ├── qa_evidence.py         # 证据登记/结果记录/哈希/校验/汇总（本地文件）
│   ├── qa_adb_helpers.sh      # 可选 adb 辅助脚本（后续有 adb 环境时用）
│   └── DEVICE-COMMANDS.md     # MCP phone / android_shell / adb 操作命令卡
└── runs/
    └── <run-id>/              # 每轮验收一个目录，例如 rc1-20261221
        ├── run.json           # 构建、APK SHA-256、设备、commit、时间
        ├── results.csv        # 本轮用例结果（唯一结果事实源）
        ├── evidence.jsonl     # 证据登记清单（含 SHA-256、敏感标记）
        ├── screenshots/       # 规范命名的截图
        ├── recordings/        # 规范命名的录屏
        ├── logs/              # 规范命名的 logcat/命令输出
        ├── notes/             # 规范命名的文字记录/prefs 导出（内部敏感）
        ├── exports/           # 脱敏后的外发副本（可选）
        ├── SHA256SUMS         # 全目录哈希清单
        └── SUMMARY.md         # 自动生成的汇总表
```

- 一个 `run-id` 对应一轮构建/设备组合，格式：小写字母/数字/连字符，如 `rc1-20261221`、`beta2-d2-20261220`。
- 每轮开始用 `qa_evidence.py init` 创建目录与 `run.json`；不要手工建空文件冒充证据。

## 2. 文件命名

### 2.1 格式

```text
<run-id>_<device>_<case>_<seq>_<slug>.<ext>
```

| 段 | 规则 | 示例 |
| --- | --- | --- |
| `run-id` | 小写字母/数字/连字符，与轮次目录一致 | `rc1-20261221` |
| `device` | `D1`–`D5`；双端用 `D5A` / `D5B` | `D2`、`D5A` |
| `case` | 用例 ID `A1`–`F5`，与 ACCEPTANCE 一致 | `A1`、`F1` |
| `seq` | 该用例内两位序号 `01`–`99`，按截图/记录顺序递增 | `01`、`02` |
| `slug` | 小写英文/数字/连字符，2–40 字符，描述画面/状态；**不含昵称、房号、口令、好友码、中文** | `welcome-empty`、`chat-dark` |
| `ext` | 截图 `png/jpg/jpeg/webp`；录屏 `mp4`；日志 `txt/log`；笔记 `md/json` | `png`、`txt` |

正则（`qa_evidence.py validate` 校验）：

```regex
^(?P<run>[a-z0-9]+(?:-[a-z0-9]+)*)_(?P<device>D[1-5][A-Z]?)_(?P<case>[A-F][1-9])_(?P<seq>\d{2})_(?P<slug>[a-z0-9]+(?:-[a-z0-9]+)*)\.(?P<ext>[a-z0-9]+)$
```

### 2.2 示例

```text
rc1-20261221_D2_A1_01_welcome-empty.png
rc1-20261221_D2_A1_02_home-lobby.png
rc1-20261221_D2_A1_03_coldstart-logcat.txt
rc1-20261221_D5A_C1_01_hello.png
rc1-20261221_D5B_C1_01_hello.png
rc1-20261221_D2_D6_03_chat-rotated.png
rc1-20261221_D4_E2_01_wide-placeholder.png
rc1-20261221_D2_F1_06_migrated-home.png
rc1-20261221_D2_D1_01_offline-send.mp4
```

### 2.3 截图规则

- 用系统原生截图（`screencap -p` 或 MCP 截图），保持 PNG 无损；不裁切、不加滤镜、不修改原图。
- 需要隐藏敏感信息时，另存 `*-redacted.png` 到 `exports/`，原图留在 `screenshots/`，并在 `evidence.jsonl`/备注注明。
- 截图应包含当前页面关键状态（顶栏连接状态、横幅、对话框、错误文案）；深色/宽屏用例保持系统栏可见，便于核对图标对比。
- 双端用例两端分别命名（`D5A`、`D5B`），同一时刻同一画面各自序号一致便于对照。
- 同一用例序号连续，不覆盖旧文件；重跑用新序号或新 `run-id`。

### 2.4 录屏规则

- 用 `screenrecord --time-limit 180 --bit-rate 4000000 /sdcard/.../xxx.mp4`（或系统录屏），单段 ≤180 秒；长流程分段并用序号区分。
- 适合：D1 断网恢复、D2 网络切换、D5 杀进程恢复、D6 旋转、E2 宽屏切换、C3 图片缩放、C4 语音播放。
- 录屏同样含敏感信息，按内部证据管理。

### 2.5 日志规则

- **每个用例一段 logcat**：操作前 `logcat -c` 清空，操作后 `logcat -d -v threadtime -t 2000` 导出（或按时间范围 `-T`），避免把整机历史日志混在一起。
- 日志文件命名 `..._logcat.txt`（或 `..._logcat-<slug>.txt` 中的 slug 段体现用途），经 `ingest --type logcat` 登记。
- 关键日志建议同时保留：`pidof com.lyrnox.qingliao`、`dumpsys activity processes` 片段、崩溃栈（如有）。
- **禁止**把 cookie、口令、好友码全文、消息正文写进备注或外发报告；`qa_evidence.py ingest` 会扫描文本证据中的 `QLF1.`、`cookie/password/口令=` 等模式并标记 `sensitive_scan.flags`，命中项只作内部证据。
- 用户可见界面不得出现异常 `toString()`、裸 HTTP 状态码、URL、cookie、口令、好友码；logcat 也不应打印这些内容，发现即记缺陷。

### 2.6 命名/记录（notes）

- 操作方式、系统设置值、模拟说明、对比结论写入 `notes/` 下的 `..._note.md`，例如：
  - `rc1-20261221_D3_E2_01_wide-sim-note.md`：写明 `wm size`、`wm density` 原始值与调整值、计算出的 `width_dp`，标注“模拟宽屏”。
  - `rc1-20261221_D2_F1_01_prefs-note.md`：迁移前后 prefs 关键字段核对结果（口令/好友码只写“一致/不一致”，不写全文）。
- 文本型笔记用 `ingest --type note` 登记（扩展名 `.md`/`.json`）。

## 3. 采集方式

| 证据 | 方式 A：MCP phone 工具 | 方式 B：`android_shell` / 宿主 adb |
| --- | --- | --- |
| 截图 | `mcp__phone__screen(image=true)` 查看；落盘用方式 B | `screencap -p /sdcard/Download/DSH-Go/qa-2.0/raw/<name>.png` 或 `adb exec-out screencap -p > <本地文件>` |
| 录屏 | 系统录屏或 `mcp__phone__open` 录屏应用 | `screenrecord --time-limit 180 /sdcard/.../raw/<name>.mp4` |
| logcat | 无法直接读 | `logcat -c`；`logcat -d -v threadtime -t 2000 > /sdcard/.../raw/<name>.txt`（或 `adb logcat -d`） |
| 系统操作 | `mcp__phone__intent`（settings 等）、界面手动操作 | `cmd uimode night yes/no/auto`、`settings put system ...`、`cmd connectivity airplane-mode enable/disable`、`am force-stop`、`am kill`、`am start -a android.intent.action.VIEW -d ...` |
| 拉取到工作区 | — | proot 内直接 `cp /sdcard/Download/DSH-Go/qa-2.0/raw/<name> artifacts/qa-2.0/runs/<run>/...` 后用 `ingest` 规范命名 |

- 具体命令见 [scripts/DEVICE-COMMANDS.md](scripts/DEVICE-COMMANDS.md) 与 [scripts/qa_adb_helpers.sh](scripts/qa_adb_helpers.sh)。
- `android_shell` 每条命令需用户原生确认、单次超时 ≤60 秒、非交互；长流程拆成多条命令；`logcat`/`screencap` 先写设备文件再拉取，避免输出截断。
- 当前 proot 环境未安装 `adb`；若后续执行环境有 adb，可直接用 `qa_adb_helpers.sh`。

## 4. 登记、哈希与校验

```bash
cd /root/workspace/qingliao-android/artifacts/qa-2.0

# 1) 初始化轮次（登记 APK SHA-256/包名/版本/权限）
python3 scripts/qa_evidence.py init --run-id rc1-20261221 --stage rc \
  --apk <RC_APK> --device D2 --device-model "<型号>" --android <版本>

# 2) 登记证据（自动复制到规范目录、按规范命名、记录 SHA-256 与敏感标记）
python3 scripts/qa_evidence.py ingest --run-id rc1-20261221 --case A1 --device D2 \
  --seq 1 --slug welcome-empty --src <原始截图路径>

# 3) 记录用例结果（Pass 必须已有该用例的证据）
python3 scripts/qa_evidence.py record --run-id rc1-20261221 --case A1 --status Pass \
  --device D2 --note "欢迎页正常，无崩溃"

# 4) 收尾
python3 scripts/qa_evidence.py hash --run-id rc1-20261221
python3 scripts/qa_evidence.py validate --run-id rc1-20261221
python3 scripts/qa_evidence.py summary --run-id rc1-20261221
```

- `ingest` 只接受轮次目录内合法路径；同名文件默认拒绝覆盖（需 `--replace`）。
- `record` 规则：
  - `Pass`：必须关联至少一份已登记且存在的证据，否则脚本报错退出；
  - `Fail`/`Blocked`：必须写 `--note` 或 `--defect`；
  - 状态支持 `Pass/Fail/Blocked/N/A/NotRun`（也接受中文 `通过/失败/阻塞/未执行`）。
- `hash` 生成 `runs/<run>/SHA256SUMS`（`sha256sum -c SHA256SUMS` 可校验；相对 `runs/<run>/` 执行）。
- `validate` 检查：证据命名、文件存在、清单哈希一致、Pass 证据关联、Fail/Blocked 备注、APK 包名。
- `summary` 生成 `SUMMARY.md`（轮次信息、状态统计、用例表、证据清单与 SHA-256）。

## 5. 敏感信息与脱敏

- 内部证据（原图/原录屏/日志/prefs 导出）包含：昵称、房号、口令、好友码、消息内容、cookie。**仅保存在 `runs/<run>/`，不直接贴公开 issue/Release/聊天**。
- 外发前脱敏：昵称打码、房号/口令/好友码替换为占位符、消息正文替换、去掉 cookie；脱敏副本放 `exports/`，命名可加 `-redacted` 后缀并保留对应原证据路径说明。
- 备注/报告只写“QLF1 文本前后一致/不一致”，不写好友码全文；只写“口令正确/错误”，不写口令。
- 截图选择时避免带入通知栏的个人通知、输入法剪贴板建议、其他应用内容；必要时用系统勿扰/隐藏通知。

## 6. 每用例最低证据对照（速查）

| 用例 | 最低证据（每设备） |
| --- | --- |
| A1/A2/A6 | 欢迎页/首页/错误态截图 ≥2 张 + logcat |
| A3/A4/A5 | 离线/恢复或切换前后截图 + logcat + 操作说明（模拟方式） |
| B1/B2/B3/B4 | 对话框/结果页截图 + logcat；B1 好友码截图仅内部 |
| B5/B6 | 触发前后截图 + logcat + 模拟方式说明 |
| C1 | D5A/D5B 双端截图各 ≥2 张 + logcat |
| C2 | 边界/分页截图或录屏 + logcat |
| C3 | 聊天/全屏/缩放/保存/清缓存后截图 + 文件列表 + logcat |
| C4 | 权限拒绝/录制/语音气泡/播放截图 + logcat |
| C5 | 文件/视频/超限/取消截图 + 保存文件校验 + logcat |
| C6/C7 | 搜索结果/删除/失败态截图 + logcat |
| D1 | 离线等待/恢复双端截图 + 录屏（可选）+ logcat |
| D2 | 录屏 + logcat |
| D3 | 各错误文案截图 + logcat + 触发方式说明 |
| D4 | 后台前/回前台截图 + logcat |
| D5 | 杀进程前/后截图 + pid 输出 + logcat（双端恢复截图） |
| D6 | 各场景旋转前后截图 + logcat |
| E1 | 深色/浅色/跟随系统关键页面截图 + 持久化核对备注 + logcat |
| E2 | 宽屏占位/聊天/切 Tab/媒体覆盖截图 + logcat（注明 D4 或模拟） |
| E3 | 200% 字体截图/录屏 + TalkBack 走查备注 + logcat |
| E4 | 小屏键盘/对话框截图 + logcat |
| F1 | 1.3.3 与 2.0 前后截图 + prefs 备份/核对输出 + logcat + 两端 APK SHA-256 |
| F2 | DEGRADED/阻断页截图 + prefs 输出 + logcat（注明注入方式） |
| F3 | 降级后/再升级后截图 + logcat |
| F4 | 长历史滚动/缓存清理截图 + logcat |
| F5 | 循环记录（起止/次数）+ logcat/内存采样 |
