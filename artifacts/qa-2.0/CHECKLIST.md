# 轻聊 Android 2.0 · 真机验收检查表（T11）

- 状态：**准备稿，全部用例 `NotRun`（未执行）**。未执行/环境不具备的用例不得勾选“通过”。
- 用例定义与门槛：`docs/2.0/ACCEPTANCE.md` §3.2 / §5.2；详细步骤：[WALKTHROUGH.md](WALKTHROUGH.md)。
- 结果取值：`Pass`（通过）/ `Fail`（失败）/ `Blocked`（环境/条件不具备）/ `N/A`（不适用）/ `NotRun`（未执行）。
- 每条用例需填：设备代号、结果、证据路径（相对 `runs/<run-id>/`）、缺陷 ID、执行人/时间、备注。
- 机器可读表：`runs/<run-id>/results.csv`（由 `scripts/qa_evidence.py` 维护，`record` 写结果，`summary` 出汇总）。

## 1. 轮次信息（执行前填写）

| 项 | 值 |
| --- | --- |
| 阶段 / 轮次 ID | `2.0.0-rc.N` / `rcN-YYYYMMDD` |
| 源码 commit | |
| versionName / versionCode | |
| APK 文件名 / SHA-256 | |
| 签名说明（debug/正式） | |
| 设备矩阵（D1/D2/D3/D4/D5A/D5B 实际型号 + Android 版本） | |
| 网络环境 | |
| 执行人 / 日期 | |

## 2. 执行前检查

- [ ] RC APK 已用 `aapt dump badging` 核对：包名 `com.lyrnox.qingliao`、versionCode ≥62、versionName `2.0.0-rc.N`、权限仅 INTERNET / ACCESS_NETWORK_STATE / RECORD_AUDIO
- [ ] 1.3.3 与 RC 签名证书一致（F1/F3 前提，已记录证书 SHA-256）
- [ ] `qa_evidence.py init` 已创建轮次目录并登记 APK SHA-256
- [ ] 设备时间/时区正常；存储空间充足；测试夹具已放入 `Download/DSH-Go/qa-2.0/fixtures/`
- [ ] 测试设备旧数据已按需备份（F1 用）或清除（A1 用）；A1 与 F1 不共用同一份数据
- [ ] 双端 D5A/D5B 已安装同一 RC，可登录不同昵称
- [ ] 已确认系统级操作方式（`mcp__phone__android_shell` 或宿主 adb），能截图落盘、取 logcat、旋转、切深色、开关飞行模式、杀进程

## 3. 核心用例（本轮重点，建议优先执行）

| 用例 | 场景 | 门槛 | 优先级 | 设备 | 结果 | 证据 | 缺陷 | 备注 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| A1 | 首次冷启动 | Alpha | 核心 | | NotRun | | | |
| A2 | 已登录冷启动 | Alpha | 核心 | | NotRun | | | |
| A6 | 登录校验/错误 | Alpha | 核心 | | NotRun | | | |
| B1 | 我的好友码 | Alpha | 核心 | | NotRun | | | |
| B2 | 添加好友 | Alpha | 核心 | | NotRun | | | |
| B3 | 建房 | Alpha | 核心 | | NotRun | | | |
| C1 | 双端实时文字 | Alpha/Beta | 核心 | | NotRun | | | |
| C2 | 文本边界/分页 | Beta | 核心 | | NotRun | | | |
| C3 | 图片 | Beta | 核心 | | NotRun | | | |
| C4 | 语音 | Beta | 核心 | | NotRun | | | |
| C5 | 文件/视频/超限 | Beta | 核心 | | NotRun | | | |
| D1 | 断网发送与恢复 | Beta | 核心 | | NotRun | | | |
| D5 | 杀进程 | Beta | 核心 | | NotRun | | | |
| D6 | 旋转 | Beta | 核心 | | NotRun | | | |
| E1 | 主题（深色/浅色/跟随系统） | Beta | 核心 | | NotRun | | | |
| E2 | 宽屏双栏 | Beta | 核心 | | NotRun | | | |
| F1 | 1.3.3 升级迁移 | Beta | 核心 | | NotRun | | | |

## 4. 扩展用例（Beta/RC 门槛全量执行）

| 用例 | 场景 | 门槛 | 优先级 | 设备 | 结果 | 证据 | 缺陷 | 备注 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| A3 | 离线冷启动 | Beta | 扩展 | | NotRun | | | |
| A4 | 会话过期/自动续期 | Beta | 扩展 | | NotRun | | | |
| A5 | 切换身份 | Beta | 扩展 | | NotRun | | | |
| B4 | 加房/深链 | Beta | 扩展 | | NotRun | | | |
| B5 | 403 自动续期 | Beta | 扩展 | | NotRun | | | |
| B6 | 限流/服务错误 | Beta | 扩展 | | NotRun | | | |
| C6 | 搜索/删除/成员 | Beta | 扩展 | | NotRun | | | |
| C7 | 媒体失败/损坏 | Beta | 扩展 | | NotRun | | | |
| D2 | 快速网络切换/退避 | Beta | 扩展 | | NotRun | | | |
| D3 | 错误态 | Beta | 扩展 | | NotRun | | | |
| D4 | 后台/前台 | Beta | 扩展 | | NotRun | | | |
| E3 | 字体缩放/TalkBack | RC | 扩展 | | NotRun | | | |
| E4 | 小屏/键盘 | Beta | 扩展 | | NotRun | | | |
| F2 | 迁移失败/重试 | RC | 扩展 | | NotRun | | | |
| F3 | 回滚 | RC | 扩展 | | NotRun | | | |
| F4 | 长历史/缓存 | Beta | 扩展 | | NotRun | | | |
| F5 | 稳定性 | RC | 扩展 | | NotRun | | | |

## 5. 每个用例的最低证据要求

| 用例类型 | 最低证据 | 说明 |
| --- | --- | --- |
| 界面/流程类（A/B/C 大部分） | 关键步骤截图（≥2 张：操作前/结果）+ 对应 logcat | 双端用例两端各出证据，设备代号 D5A/D5B 区分 |
| 动态/状态切换类（D1/D2/D5/D6/E2） | 截图 + 短录屏（可选）+ logcat | 录屏用 `screenrecord`，单段 ≤180 秒，文件名按规范 |
| 系统状态类（E1/E4/F1） | 截图 + logcat + 备注写清系统设置/操作方式 | 深色/字体/旋转/密度等模拟需注明 |
| 迁移类（F1/F2/F3） | 升级前/后截图 + prefs 备份/核对输出（内部敏感）+ logcat + 两端 APK SHA-256 | 旧键保留与 `legacy_migration_state` 需可核对 |
| 双端类（C1/C3/C4/C5/D1/D5） | D5A、D5B 双方证据 + 至少一端 logcat | 单端无法证明互通 |

## 6. 缺陷与结果规则

- [ ] 每个 `Fail` 已按 [templates/defect.md](templates/defect.md) 建缺陷并填 `defect_id`；缺陷包含用例 ID、设备、构建 SHA、复现步骤、预期/实际、证据。
- [ ] 每个 `Blocked` 已写明缺失条件（无第二台设备、无模拟代理、签名不一致、无 TalkBack 等），不得改写成 Pass。
- [ ] 每个 `Pass` 已用 `qa_evidence.py record` 关联至少一份轮次内存在的证据（脚本会强制校验）。
- [ ] 修复后重跑失败用例及受影响用例，保留旧证据与新轮次证据。
- [ ] 截图/录屏/日志含敏感信息（昵称、房号、口令、好友码、消息），仅内部保存，外发前脱敏。

## 7. 收尾检查

- [ ] `python3 scripts/qa_evidence.py hash --run-id <run>` 已生成 `SHA256SUMS`
- [ ] `python3 scripts/qa_evidence.py validate --run-id <run>` 无错误
- [ ] `python3 scripts/qa_evidence.py summary --run-id <run>` 已生成 `SUMMARY.md`
- [ ] 34 条用例全部有状态（无遗漏 NotRun 未说明）
- [ ] 按 ACCEPTANCE §5.2 对应阶段门槛核对；P0/P1 阻断项已列出
- [ ] 签署模板 [templates/signoff.md](templates/signoff.md) 已填写；未执行/Blocked 项未计入通过

## 8. 阶段门槛速查（摘自 ACCEPTANCE §5.2）

| 阶段 | 真机必须通过（摘要） |
| --- | --- |
| Alpha | A1/A2/A6、B1/B2/B3、C1 单机/双端文字、D6 基础旋转、E1 基础深色；L1/L3 通过 |
| Beta | A1–A6、B1–B6、C1–C7、D1–D6、E1/E2/E4、F1/F4，至少 2 台实体设备 + 2 个 API 版本；双端实时/媒体；F1 升级；无 P0/未处理 P1 |
| RC | A–F 全量（含 E3 TalkBack/大字体、F2/F3/F5）在 ≥3 台设备（含 D4 宽屏、D1 或 D2、D3）通过；双端全流程；L1/L2/L3 全绿；稳定性循环通过；无 P0/P1 |
| 正式版 | 从 1.3.3 覆盖升级通过；全量核心回归；后端零改动；包名/权限/版本检查；无 P0/P1 |
