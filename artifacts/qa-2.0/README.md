# 轻聊 Android 2.0 · 真机验收材料（T11）

> **当前状态：仅完成验收准备，尚未构建、安装或操作手机；没有任何真机用例被标为通过。**
> 本目录只包含真机走查脚本、检查表、证据规范与本地辅助脚本，供 RC 产出后由主代理执行真机验收。

## 文件导航

| 文件 | 用途 |
| --- | --- |
| [WALKTHROUGH.md](WALKTHROUGH.md) | 详细真机走查脚本：执行前准备 + A1–F5 每个用例的操作步骤、预期、证据点、判定要点 |
| [CHECKLIST.md](CHECKLIST.md) | 验收检查表：34 条用例状态表（全部 `NotRun`）、执行前/收尾/阶段门槛清单 |
| [EVIDENCE-NAMING.md](EVIDENCE-NAMING.md) | 截图/录屏/日志命名规范、目录结构、采集方式、SHA-256、脱敏规则 |
| [PREP-REPORT.md](PREP-REPORT.md) | 本轮准备结果报告（覆盖矩阵、已做校验、遗留事项） |
| [templates/results.csv](templates/results.csv) | 机器可读结果模板（34 条用例，状态 `NotRun`） |
| [templates/defect.md](templates/defect.md) | 缺陷记录模板 |
| [templates/signoff.md](templates/signoff.md) | 验收签署模板 |
| [scripts/qa_evidence.py](scripts/qa_evidence.py) | 本地证据工具：init / set-apk / ingest / record / hash / validate / summary |
| [scripts/qa_adb_helpers.sh](scripts/qa_adb_helpers.sh) | 可选 adb 辅助脚本（后续有 adb 环境时使用；当前 proot 无 adb） |
| [scripts/DEVICE-COMMANDS.md](scripts/DEVICE-COMMANDS.md) | MCP phone / android_shell / adb 操作命令卡（截图、日志、旋转、深色、飞行模式、杀进程、深链、prefs 核对、夹具） |
| `runs/` | 真机执行轮次目录（当前为空；执行时按 `runs/<run-id>/` 生成） |

## 执行顺序（RC 产出后）

1. 核对 RC APK：`aapt dump badging`（包名 `com.lyrnox.qingliao`、版本/权限）、`apksigner verify --print-certs`（与 1.3.3 签名一致，F1/F3 前提）、`sha256sum`。
2. 初始化轮次并登记 APK：
   ```bash
   cd /root/workspace/qingliao-android/artifacts/qa-2.0
   python3 scripts/qa_evidence.py init --run-id rc1-YYYYMMDD --stage rc \
     --apk <RC_APK> --device D2 --device-model "<型号>" --android <版本>
   ```
3. 按 [WALKTHROUGH.md](WALKTHROUGH.md) §1 做准备（设备基线、夹具、双端），按 §2–§10 执行用例（优先核心用例，再补扩展用例）。
4. 每个用例：清 logcat → 操作并截图/录屏 → 导出 logcat → `qa_evidence.py ingest` 登记 → `qa_evidence.py record` 记录结果；失败按 [templates/defect.md](templates/defect.md) 建缺陷。
5. 收尾：
   ```bash
   python3 scripts/qa_evidence.py hash --run-id rc1-YYYYMMDD
   python3 scripts/qa_evidence.py validate --run-id rc1-YYYYMMDD
   python3 scripts/qa_evidence.py summary --run-id rc1-YYYYMMDD
   ```
   生成 `runs/<run-id>/SUMMARY.md`、`SHA256SUMS`，按 [templates/signoff.md](templates/signoff.md) 签署。

## 覆盖范围（对应用户/主代理要求）

| 要求项 | 用例 ID | 走查位置 |
| --- | --- | --- |
| 登录 | A1、A2、A6（扩展 A3、A4、A5） | WALKTHROUGH §2 |
| 好友码 | B1、B2 | §3 |
| 建房 | B3（扩展 B4 加房/深链） | §3 |
| 文字 | C1、C2（扩展 C6） | §4 |
| 图片 | C3（扩展 C7） | §4 |
| 文件 | C5 | §4 |
| 语音 | C4 | §4 |
| 断网 | D1（扩展 D2、D3） | §5 |
| 杀进程 | D5（扩展 D4） | §6 |
| 旋转 | D6 | §7 |
| 深色/主题 | E1（扩展 E3、E4） | §8 |
| 宽屏 | E2 | §9 |
| 旧数据迁移 | F1（扩展 F2、F3、F4、F5） | §10 |

## 规则与边界

- 依据：`docs/2.0/ACCEPTANCE.md` §3.2/§5.2、`docs/2.0/ARCHITECTURE.md`、`docs/2.0/DATA-CONTRACT.md`；用例 ID 与 ACCEPTANCE 一致（A1–F5，共 34 条）。
- **未执行写 `NotRun`，环境不具备写 `Blocked`，未执行不得标 `Pass`**；模拟器/桩/模拟宽屏结果不能替代真机门槛，模拟操作必须在备注注明。
- 只写 `artifacts/qa-2.0/**`；不改产品代码、不改后端、不改 `docs/2.0/**`。
- 截图/录屏/日志/prefs 导出含昵称、房号、口令、好友码、消息内容，属内部证据；外发前脱敏。
- 本目录脚本仅做本地文件操作，不构建、不安装、不连接或操作手机。
