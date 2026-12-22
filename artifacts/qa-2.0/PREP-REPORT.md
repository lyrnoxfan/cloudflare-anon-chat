# T11 真机验收准备 · 结果报告

- 日期：2026-12-21
- 代理：`t11-device-qa-prep`（task-36）
- 项目：`/root/workspace/qingliao-android`，分支 `feat/android-2.0.0`
- 本轮性质：**仅准备**。未构建、未安装、未操作手机；**没有任何真机用例被执行或标为通过**。
- 写入范围：仅 `artifacts/qa-2.0/**`（未改产品代码、后端、`docs/2.0/**`）。

## 1. 准备结果

| 产出 | 路径 | 说明 |
| --- | --- | --- |
| 导航与使用说明 | [README.md](README.md) | 文件导航、RC 到位后的执行顺序、覆盖矩阵、规则边界 |
| 详细真机走查脚本 | [WALKTHROUGH.md](WALKTHROUGH.md)（534 行） | 执行前准备 + A1–F5 共 34 条用例的步骤/预期/证据/判定；核心流程逐条展开，扩展用例给出可执行要点 |
| 验收检查表 | [CHECKLIST.md](CHECKLIST.md)（110 行） | 34 条用例状态表（全部 `NotRun`）、执行前/收尾检查、最低证据要求、阶段门槛速查 |
| 证据命名规范 | [EVIDENCE-NAMING.md](EVIDENCE-NAMING.md)（186 行） | 目录结构、文件名正则与示例、截图/录屏/日志规则、采集方式、登记/哈希/校验流程、脱敏规则 |
| 结果模板 | [templates/results.csv](templates/results.csv) | 34 条用例、状态全部 `NotRun`；脚本 `init` 会复制到轮次目录 |
| 缺陷/签署模板 | [templates/defect.md](templates/defect.md)、[templates/signoff.md](templates/signoff.md) | 缺陷字段对齐 ACCEPTANCE §4/§6 |
| 证据工具 | [scripts/qa_evidence.py](scripts/qa_evidence.py)（650 行，可执行） | `init / set-apk / ingest / record / hash / validate / summary / cases`；纯标准库，仅本地文件操作 |
| adb 辅助脚本 | [scripts/qa_adb_helpers.sh](scripts/qa_adb_helpers.sh)（315 行，可执行） | 可选；截图/日志规范落盘、旋转/深色/飞行模式/字体/密度、force-stop/am kill、深链、prefs 导出、APK 信息 |
| 设备命令卡 | [scripts/DEVICE-COMMANDS.md](scripts/DEVICE-COMMANDS.md)（130 行） | MCP phone / `android_shell` / adb 等价命令、夹具生成、宽屏 dp 计算、run-as 核对、输入辅助 |

## 2. 覆盖矩阵（主代理要求项 → 用例 → 走查位置）

| 要求项 | 用例 ID | 状态 | 走查位置 |
| --- | --- | --- | --- |
| 登录 | A1 首次冷启动、A2 已登录冷启动、A6 登录校验/错误（扩展 A3 离线、A4 过期续期、A5 切换身份） | NotRun | WALKTHROUGH §2 |
| 好友码 | B1 我的好友码（只建一次/QLF1 稳定/复制分享/杀进程复用）、B2 添加好友（含前后文字/非法码/重复/备注/删除） | NotRun | §3 |
| 建房 | B3 建房（空名/口令 <8/边界/同名房/房号复制；扩展 B4 加房/深链） | NotRun | §3 |
| 文字 | C1 双端实时（去重/输入中/在线数/重连补拉）、C2 边界与分页（空白/1/4000/4001/50 条分页/离线） | NotRun | §4 |
| 图片 | C3 图片（发送/接收/全屏缩放拖动/返回位置/保存到 Downloads/Qingliao/清缓存重下/失败态） | NotRun | §4 |
| 文件 | C5 文件（上传/进度/取消/文件名大小/保存/超限 50MB/视频播放/过期） | NotRun | §4 |
| 语音 | C4 语音（权限拒绝与允许/录制/过短 <500B/60 秒自动停/播放互斥/离开释放/旋转中断） | NotRun | §4 |
| 断网 | D1 断网发送与恢复（离线入队/重连 resync/续发一次/对端消息补齐；扩展 D2 快速切换、D3 错误态） | NotRun | §5 |
| 杀进程 | D5 杀进程（`am kill` 系统回收 + 划掉任务：草稿/Outbox/当前会话恢复且不重复发送；扩展 D4 后台/前台） | NotRun | §6 |
| 旋转 | D6 旋转（欢迎页/首页/聊天+键盘/媒体/对话框/窄宽屏切换） | NotRun | §7 |
| 深色 | E1 主题（深色/浅色/跟随系统、立即生效、杀进程持久化、系统栏、对比度、错误/空态/媒体；扩展 E3 字体/TalkBack、E4 小屏键盘） | NotRun | §8 |
| 宽屏 | E2 宽屏双栏（≥840dp：Rail+列表+右栏、占位、切 Tab 保留右栏、切会话替换、媒体全窗、竖屏回退） | NotRun | §9 |
| 旧数据迁移 | F1 1.3.3 覆盖升级（好友/房间/备注/置顶/免打扰/归档/未读/口令/好友码/主题/昵称/身份、lobby、旧键保留、幂等；扩展 F2 损坏/重试、F3 回滚、F4 长历史、F5 稳定性） | NotRun | §10 |

其余 ACCEPTANCE 用例（B5 403 续期、B6 限流、C6 搜索删除成员、C7 媒体失败）也在 WALKTHROUGH 中给出步骤或要点，CHECKLIST/CSV 中全部列出。

## 3. 本轮已做的校验（仅本地，不涉及手机/构建）

| 校验 | 结果 |
| --- | --- |
| `python3 -m py_compile scripts/qa_evidence.py` | 通过 |
| `qa_evidence.py` 合成数据自测（`QA_ROOT=/tmp/qa-test`，假 PNG/日志，**不是真机证据**）：`init → ingest → record → hash → validate → summary` | 通过；无证据时 `record --status Pass` 被拒绝（exit 2）；`Blocked` 无备注被拒绝；含 `QLF1.`/`cookie=` 的日志被标记 `friend_code, credential_field`；`validate` 0 错误；`summary` 生成正确（测试目录在 `/tmp`，未写入本目录） |
| `bash -n scripts/qa_adb_helpers.sh` | 通过 |
| `scripts/qa_adb_helpers.sh help` | 正常；`check` 在无 adb 的 proot 中按预期提示改用 `android_shell`/宿主 adb |
| `templates/results.csv` | 34 条用例，状态全部 `NotRun`，与 ACCEPTANCE §3.2 用例 ID 一一对应 |
| 写范围检查 | 仅新增 `artifacts/qa-2.0/**`；未构建、未安装、未调用手机工具 |

## 4. 关键执行约定（供主代理直接照用）

1. **证据命名**：`<run>_<device>_<case>_<seq>_<slug>.<ext>`，如 `rc1-20261221_D2_A1_01_welcome-empty.png`；设备 `D1–D5`（双端 `D5A/D5B`），slug 小写英文、不含昵称/房号/口令/好友码。
2. **证据工具**：`init` 登记 APK SHA-256/版本/包名/commit → 每步 `ingest` 登记证据（自动规范命名、SHA-256、敏感模式扫描）→ `record` 写结果（`Pass` 强制要求已登记证据）→ `hash / validate / summary`。
3. **结果规则**：只用 `Pass / Fail / Blocked / N/A / NotRun`；未执行 `NotRun`；环境不具备 `Blocked` 并写原因；模拟宽屏/模拟 401/测试构建必须在备注注明，不得替代 D4/真机门槛。
4. **系统操作**：当前 proot 无 `adb`；用 `mcp__phone__android_shell` 执行命令卡中的截图/日志/旋转/深色/飞行模式/杀进程命令（单条 ≤60 秒，录屏 ≤50 秒分段），用 `mcp__phone__*` 操作界面；宿主有 adb 时可用 `qa_adb_helpers.sh`。

## 5. 遗留事项与风险（执行前需确认）

| 项 | 说明 | 处理 |
| --- | --- | --- |
| RC APK 尚未产出 | 当前 `android/releases/1.3.3/` 只有 README，无 APK 文件；`android/app/build/outputs` 尚无产物 | RC 产出后 `init --apk` 或 `set-apk` 补录 SHA-256/版本/包名/权限 |
| 1.3.3 APK 需获取 | F1/F3 需 1.3.3（versionCode 61）真实安装包，且与 RC **同签名** | 从 CI/历史 Release 取得；签名不一致时 F1/F3 记 `Blocked`，不得卸载重装冒充升级 |
| 2.0 UI 尚未合入 | 当前分支正在并行实现 T3–T10；走查文案依据 `docs/2.0/ARCHITECTURE.md §5.3` 与 ACCEPTANCE，最终入口名/文案可能略有差异 | RC 上对照实际界面；语义一致记录差异不判 Fail，行为缺失判 Fail |
| 设备矩阵 | RC 门槛需 D4 宽屏真机、D1/D2/D3 至少三台；双端需两台实体设备；E3 需 TalkBack；F2/401/403/429/5xx 需测试构建或 Mock 代理 | 不具备时相关用例记 `Blocked`，不得用模拟/桩结果写 Pass |
| `android_shell` 限制 | 每条命令需原生确认、≤60 秒、非交互；Shizuku 下 logcat/prefs/设置写入权限可能受限 | 拆条执行；权限不足改用宿主 adb 或由用户手动操作并在备注注明 |
| 文档同步 | `docs/2.0/AGENT-SCOPES.md` 尚未出现（ACCEPTANCE 引用）；若 T1 调整 ACCEPTANCE 用例/门槛 | 同步更新 `CHECKLIST.md`、`templates/results.csv` 与 `qa_evidence.py` 内嵌 `CASES` 列表 |
| 敏感信息 | 截图/录屏/日志/prefs 含昵称、房号、口令、好友码、消息内容 | 原件仅存 `runs/<run>/`；外发前脱敏放 `exports/`；不把完整好友码/口令写进报告 |

## 6. 明确声明

- 本轮**未构建 APK、未安装应用、未操作手机、未执行任何真机用例**。
- 34 条用例当前全部为 `NotRun`；**没有真机通过结论**，也不得将本报告或走查脚本当作验收通过证据。
- 真机执行与结果记录由主代理在 RC 产出后按 [README.md](README.md) 流程进行。
