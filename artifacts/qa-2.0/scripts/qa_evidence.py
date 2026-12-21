#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""轻聊 Android 2.0 真机验收证据工具。

只做本地文件操作：初始化验收轮次、登记/规范命名证据、记录用例结果、
生成 SHA256 清单与汇总报告。不构建、不安装、不连接或操作手机。

用法示例：
  python3 qa_evidence.py init --run-id rc1-20261221 --apk /path/rc1.apk \
      --stage rc --device D2 --device-model "Pixel 7" --android 14
  python3 qa_evidence.py ingest --run-id rc1-20261221 --case A1 --device D2 \
      --seq 1 --slug welcome-empty --type screenshot --src /sdcard/Download/DSH-Go/qa-2.0/A1-01.png
  python3 qa_evidence.py record --run-id rc1-20261221 --case A1 --status Pass --device D2 --note "欢迎页正常"
  python3 qa_evidence.py hash --run-id rc1-20261221
  python3 qa_evidence.py validate --run-id rc1-20261221
  python3 qa_evidence.py summary --run-id rc1-20261221
"""
import argparse
import csv
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path(os.environ.get("QA_ROOT", str(Path(__file__).resolve().parent.parent)))
RUNS_DIR = ROOT / "runs"
TEMPLATES_DIR = ROOT / "templates"
EXPECTED_PACKAGE = "com.lyrnox.qingliao"

RUN_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")
DEVICE_RE = re.compile(r"^D[1-5][A-Z]?$")
CASE_RE = re.compile(r"^[A-F][1-9]$")
SLUG_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")
EVIDENCE_RE = re.compile(
    r"^(?P<run>[a-z0-9]+(?:-[a-z0-9]+)*)_(?P<device>D[1-5][A-Z]?)_"
    r"(?P<case>[A-F][1-9])_(?P<seq>\d{2})_(?P<slug>[a-z0-9]+(?:-[a-z0-9]+)*)\.(?P<ext>[a-z0-9]+)$"
)

TYPES = {
    "screenshot": {"dir": "screenshots", "exts": {".png", ".jpg", ".jpeg", ".webp"}},
    "recording": {"dir": "recordings", "exts": {".mp4"}},
    "logcat": {"dir": "logs", "exts": {".txt", ".log"}},
    "note": {"dir": "notes", "exts": {".md", ".json"}},
}
EXT_TO_TYPE = {
    ".png": "screenshot", ".jpg": "screenshot", ".jpeg": "screenshot", ".webp": "screenshot",
    ".mp4": "recording",
    ".txt": "logcat", ".log": "logcat",
    ".md": "note", ".json": "note",
}
TEXT_EXTS = {".txt", ".log", ".md", ".json"}

SENSITIVE_PATTERNS = [
    ("friend_code", re.compile(r"QLF1\.[A-Za-z0-9_-]{8,}")),
    ("credential_field", re.compile(
        r"(?i)(cookie|authorization|token|session|password|passwd|口令)\s*[:=]\s*\S+")),
    ("json_password", re.compile(r"(?i)\"password\"\s*:\s*\"[^\"]+\"")),
]

STATUS_ALIASES = {
    "NotRun": "NotRun", "未执行": "NotRun", "notrun": "NotRun",
    "Pass": "Pass", "通过": "Pass", "pass": "Pass",
    "Fail": "Fail", "失败": "Fail", "fail": "Fail",
    "Blocked": "Blocked", "阻塞": "Blocked", "blocked": "Blocked",
    "N/A": "N/A", "n/a": "N/A", "NA": "N/A",
}
STATUSES = ("NotRun", "Pass", "Fail", "Blocked", "N/A")

# 与 docs/2.0/ACCEPTANCE.md §3.2 对齐：case_id, title, gate, priority
CASES = [
    ("A1", "首次冷启动", "Alpha", "核心"),
    ("A2", "已登录冷启动", "Alpha", "核心"),
    ("A3", "离线冷启动", "Beta", "扩展"),
    ("A4", "会话过期/自动续期", "Beta", "扩展"),
    ("A5", "切换身份", "Beta", "扩展"),
    ("A6", "登录校验/错误", "Alpha", "核心"),
    ("B1", "我的好友码", "Alpha", "核心"),
    ("B2", "添加好友", "Alpha", "核心"),
    ("B3", "建房", "Alpha", "核心"),
    ("B4", "加房/深链", "Beta", "扩展"),
    ("B5", "403 自动续期", "Beta", "扩展"),
    ("B6", "限流/服务错误", "Beta", "扩展"),
    ("C1", "双端实时文字", "Alpha(单机)/Beta(双端)", "核心"),
    ("C2", "文本边界/分页", "Beta", "核心"),
    ("C3", "图片", "Beta", "核心"),
    ("C4", "语音", "Beta", "核心"),
    ("C5", "文件/视频/超限", "Beta", "核心"),
    ("C6", "搜索/删除/成员", "Beta", "扩展"),
    ("C7", "媒体失败/损坏", "Beta", "扩展"),
    ("D1", "断网发送与恢复", "Beta", "核心"),
    ("D2", "快速网络切换/退避", "Beta", "扩展"),
    ("D3", "错误态", "Beta", "扩展"),
    ("D4", "后台/前台", "Beta", "扩展"),
    ("D5", "杀进程", "Beta", "核心"),
    ("D6", "旋转", "Beta", "核心"),
    ("E1", "主题", "Beta", "核心"),
    ("E2", "宽屏双栏", "Beta", "核心"),
    ("E3", "字体缩放/TalkBack", "RC", "扩展"),
    ("E4", "小屏/键盘", "Beta", "扩展"),
    ("F1", "1.3.3 升级", "Beta", "核心"),
    ("F2", "迁移失败/重试", "RC", "扩展"),
    ("F3", "回滚", "RC", "扩展"),
    ("F4", "长历史/缓存", "Beta", "扩展"),
    ("F5", "稳定性", "RC", "扩展"),
]
CASE_TITLES = {c[0]: c[1] for c in CASES}
CSV_HEADER = ["case_id", "title", "gate", "priority", "device", "status",
              "evidence", "defect_id", "executor", "executed_at", "note"]


def now_iso():
    return datetime.now().astimezone().isoformat(timespec="seconds")


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def rel_to(path, base):
    try:
        return str(Path(path).resolve().relative_to(Path(base).resolve()))
    except ValueError:
        return str(path)


def fail(msg, code=2):
    print(f"[错误] {msg}", file=sys.stderr)
    sys.exit(code)


def run_cmd(args):
    try:
        return subprocess.run(args, capture_output=True, text=True, timeout=20)
    except Exception:
        return None


def apk_metadata(apk_path):
    apk = Path(apk_path).expanduser().resolve()
    if not apk.is_file():
        fail(f"APK 不存在：{apk}")
    info = {
        "path": str(apk),
        "filename": apk.name,
        "size_bytes": apk.stat().st_size,
        "sha256": sha256_file(apk),
        "package": None,
        "version_name": None,
        "version_code": None,
        "min_sdk": None,
        "target_sdk": None,
        "permissions": [],
    }
    res = run_cmd(["aapt", "dump", "badging", str(apk)])
    if res is not None and res.returncode == 0:
        out = res.stdout
        m = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']*)'", out)
        if m:
            info["package"], info["version_code"], info["version_name"] = m.group(1), m.group(2), m.group(3)
        m = re.search(r"sdkVersion:'([^']+)'", out)
        if m:
            info["min_sdk"] = m.group(1)
        m = re.search(r"targetSdkVersion:'([^']+)'", out)
        if m:
            info["target_sdk"] = m.group(1)
        info["permissions"] = sorted(set(re.findall(r"uses-permission: name='([^']+)'", out)))
    else:
        info["aapt_note"] = "aapt 不可用或解析失败；请后续补录包名/版本/权限"
    return info


def git_commit():
    repo = ROOT.parent.parent
    res = run_cmd(["git", "-C", str(repo), "rev-parse", "HEAD"])
    if res is not None and res.returncode == 0:
        return res.stdout.strip()
    return None


def run_dir(run_id):
    if not RUN_RE.match(run_id):
        fail(f"run-id 只能是小写字母/数字/连字符：{run_id}")
    d = RUNS_DIR / run_id
    if not d.is_dir():
        fail(f"验收轮次不存在：{d}（先执行 init）")
    return d


def load_run(run_id):
    d = run_dir(run_id)
    meta_path = d / "run.json"
    if not meta_path.is_file():
        fail(f"缺少 {meta_path}")
    return d, json.loads(meta_path.read_text(encoding="utf-8"))


def write_run(d, meta):
    (d / "run.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def write_results_csv(path, existing=None):
    existing_by_case = {}
    if existing:
        with open(existing, "r", encoding="utf-8", newline="") as f:
            for row in csv.DictReader(f):
                existing_by_case[row.get("case_id", "")] = row
    rows = []
    for case_id, title, gate, priority in CASES:
        row = {
            "case_id": case_id, "title": title, "gate": gate, "priority": priority,
            "device": "", "status": "NotRun", "evidence": "", "defect_id": "",
            "executor": "", "executed_at": "", "note": "",
        }
        if case_id in existing_by_case:
            row.update({k: existing_by_case[case_id].get(k, row[k]) for k in CSV_HEADER})
        rows.append(row)
    with open(path, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=CSV_HEADER)
        w.writeheader()
        w.writerows(rows)


def read_results(d):
    p = d / "results.csv"
    if not p.is_file():
        write_results_csv(p)
    with open(p, "r", encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def manifest_path(d):
    return d / "evidence.jsonl"


def read_manifest(d):
    p = manifest_path(d)
    if not p.is_file():
        return []
    entries = []
    for line in p.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line:
            entries.append(json.loads(line))
    return entries


def append_manifest(d, entry):
    with open(manifest_path(d), "a", encoding="utf-8") as f:
        f.write(json.dumps(entry, ensure_ascii=False) + "\n")


def scan_sensitive(path, ext):
    if ext not in TEXT_EXTS:
        return {"scanned": False, "flags": []}
    try:
        text = path.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return {"scanned": False, "flags": []}
    flags = [name for name, pat in SENSITIVE_PATTERNS if pat.search(text)]
    return {"scanned": True, "flags": flags}


def canonical_name(run_id, device, case_id, seq, slug, ext):
    return f"{run_id}_{device}_{case_id}_{seq:02d}_{slug}{ext}"


def cmd_init(args):
    run_id = args.run_id
    if not RUN_RE.match(run_id):
        fail("run-id 只能包含小写字母、数字和连字符，例如 rc1-20261221")
    if args.device and not DEVICE_RE.match(args.device):
        fail("device 代号需匹配 D1..D5（双端可用 D5A/D5B）")
    d = RUNS_DIR / run_id
    if d.exists() and not args.force:
        fail(f"轮次目录已存在：{d}（如需重建加 --force，注意会保留旧证据文件）")
    for sub in ("screenshots", "recordings", "logs", "notes", "exports"):
        (d / sub).mkdir(parents=True, exist_ok=True)
    results_csv = d / "results.csv"
    if results_csv.exists():
        write_results_csv(results_csv, existing=results_csv)
    elif (TEMPLATES_DIR / "results.csv").is_file():
        shutil.copy2(TEMPLATES_DIR / "results.csv", results_csv)
    else:
        write_results_csv(results_csv)

    meta = {
        "schema": 1,
        "run_id": run_id,
        "stage": args.stage,
        "status": "in_progress",
        "prep_only": False,
        "created_at": now_iso(),
        "executor": args.executor or os.environ.get("USER", ""),
        "source_commit": args.commit or git_commit(),
        "apk": apk_metadata(args.apk) if args.apk else None,
        "device": {
            "code": args.device,
            "model": args.device_model,
            "android": args.android,
            "build": args.device_build,
            "notes": args.device_notes,
        },
        "notes": args.note,
    }
    write_run(d, meta)
    print(f"已初始化验收轮次：{d}")
    print(f"  results.csv：{results_csv}（{len(CASES)} 条用例，全部 NotRun）")
    if meta["apk"]:
        a = meta["apk"]
        print(f"  APK：{a['filename']} sha256={a['sha256']} version={a['version_name']}({a['version_code']}) package={a['package']}")
        if a.get("package") and a["package"] != EXPECTED_PACKAGE:
            print(f"  [警告] 包名不是 {EXPECTED_PACKAGE}：{a['package']}")
    else:
        print("  [提示] 未登记 APK；RC 产出后用 set-apk 补录")
    print("下一步：按 WALKTHROUGH.md 执行，用 ingest 登记证据、record 记录结果。")


def cmd_set_apk(args):
    d, meta = load_run(args.run_id)
    meta["apk"] = apk_metadata(args.apk)
    write_run(d, meta)
    a = meta["apk"]
    print(f"已更新 APK：{a['filename']} sha256={a['sha256']} version={a['version_name']}({a['version_code']}) package={a['package']}")


def cmd_ingest(args):
    d, meta = load_run(args.run_id)
    if not CASE_RE.match(args.case):
        fail("case 需为 A1..F5 之一")
    if not DEVICE_RE.match(args.device):
        fail("device 需为 D1..D5（双端可用 D5A/D5B）")
    if not (1 <= args.seq <= 99):
        fail("seq 需在 01..99 之间")
    if not SLUG_RE.match(args.slug):
        fail("slug 只能是小写字母/数字/连字符（如 welcome-empty）")
    src = Path(args.src).expanduser().resolve()
    if not src.is_file():
        fail(f"源文件不存在：{src}")
    ext = src.suffix.lower()
    typ = args.type or EXT_TO_TYPE.get(ext)
    if typ not in TYPES:
        fail(f"无法判定证据类型（扩展名 {ext}）；请用 --type screenshot|recording|logcat|note")
    if ext not in TYPES[typ]["exts"]:
        fail(f"类型 {typ} 不支持扩展名 {ext}")
    name = canonical_name(args.run_id, args.device, args.case, args.seq, args.slug, ext)
    dest = d / TYPES[typ]["dir"] / name
    if dest.exists() and not args.replace:
        fail(f"目标已存在：{dest}（覆盖请加 --replace）")
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(src, dest)
    digest = sha256_file(dest)
    scan = scan_sensitive(dest, ext)
    entry = {
        "case_id": args.case,
        "device": args.device,
        "seq": args.seq,
        "slug": args.slug,
        "type": typ,
        "path": rel_to(dest, d),
        "filename": name,
        "sha256": digest,
        "bytes": dest.stat().st_size,
        "ingested_at": now_iso(),
        "note": args.note or "",
        "sensitive_scan": scan,
    }
    if args.replace:
        keep = [e for e in read_manifest(d) if e.get("path") != entry["path"]]
        manifest_path(d).write_text("".join(json.dumps(e, ensure_ascii=False) + "\n" for e in keep), encoding="utf-8")
    append_manifest(d, entry)
    print(f"已登记证据：{entry['path']}")
    print(f"  sha256={digest} bytes={entry['bytes']}")
    if scan["flags"]:
        print(f"  [敏感标记] 命中：{', '.join(scan['flags'])}；仅作内部证据，外发前脱敏")
    elif not scan["scanned"]:
        print("  [提示] 二进制文件未做敏感文本扫描；截图/录屏按内部敏感证据管理")


def cmd_record(args):
    d, meta = load_run(args.run_id)
    status = STATUS_ALIASES.get(args.status, STATUS_ALIASES.get(args.status.lower()))
    if status is None:
        fail(f"status 仅支持：{', '.join(STATUSES)}（或中文 通过/失败/阻塞/未执行）")
    rows = read_results(d)
    target = next((r for r in rows if r["case_id"] == args.case), None)
    if target is None:
        fail(f"未知用例：{args.case}")
    manifest = read_manifest(d)
    evidence = []
    if args.evidence:
        evidence = [x.strip() for x in args.evidence.split(",") if x.strip()]
    registered = [e["path"] for e in manifest if e.get("case_id") == args.case and (d / e["path"]).is_file()]
    if status == "Pass":
        available = registered + [p for p in evidence if (d / p).is_file()]
        if not available:
            fail("Pass 必须至少关联一份已登记且存在的证据（先 ingest，再用 --evidence 或直接登记）")
        if args.evidence and any(not (d / p).is_file() for p in evidence):
            fail("--evidence 中存在轮次目录内不存在的文件")
    if status in ("Fail", "Blocked") and not (args.note or args.defect):
        fail(f"{status} 必须填写 --note 或 --defect")
    target["status"] = status
    if args.device:
        target["device"] = args.device
    target["evidence"] = ";".join(evidence if evidence else registered)
    if args.defect:
        target["defect_id"] = args.defect
    target["executor"] = args.executor or meta.get("executor", "")
    target["executed_at"] = now_iso() if status != "NotRun" else ""
    target["note"] = args.note or target.get("note", "")
    with open(d / "results.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=CSV_HEADER)
        w.writeheader()
        w.writerows(rows)
    print(f"已记录 {args.case}（{CASE_TITLES.get(args.case, '')}）：{status}")
    if registered and not args.evidence:
        print(f"  关联证据（已登记）：{len(registered)} 份")


def cmd_hash(args):
    d, meta = load_run(args.run_id)
    files = []
    for p in sorted(d.rglob("*")):
        if not p.is_file():
            continue
        rel = p.relative_to(d).as_posix()
        if rel in ("SHA256SUMS",):
            continue
        if rel.startswith("exports/") and rel == "exports/SHA256SUMS":
            continue
        files.append((rel, p))
    lines = []
    for rel, p in files:
        lines.append(f"{sha256_file(p)}  {rel}")
    (d / "SHA256SUMS").write_text("\n".join(lines) + "\n", encoding="utf-8")
    meta["hashed_at"] = now_iso()
    write_run(d, meta)
    print(f"已生成 {d / 'SHA256SUMS'}（{len(lines)} 个文件）")


def cmd_validate(args):
    d, meta = load_run(args.run_id)
    errors, warnings = [], []
    manifest = read_manifest(d)
    rows = read_results(d)
    # 1) results.csv 状态与证据
    for r in rows:
        st = r["status"]
        if st not in STATUSES:
            errors.append(f"results.csv {r['case_id']} 状态非法：{st}")
        if st == "Pass":
            ev = [x for x in (r.get("evidence") or "").split(";") if x]
            if not ev:
                errors.append(f"{r['case_id']} 标为 Pass 但没有证据路径")
            for p in ev:
                if not (d / p).is_file():
                    errors.append(f"{r['case_id']} 证据文件缺失：{p}")
        if st in ("Fail", "Blocked") and not (r.get("note") or r.get("defect_id")):
            warnings.append(f"{r['case_id']} 标为 {st} 但未写 note/defect_id")
    # 2) 证据文件命名与哈希
    for e in manifest:
        p = d / e["path"]
        if not p.is_file():
            errors.append(f"证据缺失：{e['path']}")
            continue
        if not EVIDENCE_RE.match(p.name):
            errors.append(f"命名不符合规范：{e['path']}")
        if sha256_file(p) != e["sha256"]:
            errors.append(f"证据哈希不一致（文件被改动）：{e['path']}")
    for sub in ("screenshots", "recordings", "logs", "notes"):
        folder = d / sub
        if not folder.is_dir():
            continue
        for p in folder.iterdir():
            if p.is_file() and not EVIDENCE_RE.match(p.name):
                warnings.append(f"未登记/命名不合规文件：{sub}/{p.name}")
    # 3) 运行元数据
    if not meta.get("apk"):
        warnings.append("run.json 未登记 APK（SHA256/版本/包名）")
    else:
        apk = meta["apk"]
        if apk.get("package") and apk["package"] != EXPECTED_PACKAGE:
            errors.append(f"APK 包名不符：{apk['package']}")
    passed = sum(1 for r in rows if r["status"] == "Pass")
    print(f"校验轮次 {args.run_id}：Pass={passed}，问题={len(errors)}，警告={len(warnings)}")
    for w in warnings:
        print(f"  [警告] {w}")
    for e in errors:
        print(f"  [错误] {e}")
    sys.exit(1 if errors else 0)


def cmd_summary(args):
    d, meta = load_run(args.run_id)
    rows = read_results(d)
    manifest = read_manifest(d)
    counts = {s: sum(1 for r in rows if r["status"] == s) for s in STATUSES}
    lines = []
    lines.append(f"# 真机验收汇总 · {args.run_id}")
    lines.append("")
    lines.append("> 本文件由 `scripts/qa_evidence.py summary` 生成。状态为 `NotRun` 的用例未执行，**未执行项不得视为通过**。")
    lines.append("")
    lines.append("## 轮次信息")
    lines.append("")
    lines.append(f"- 阶段：{meta.get('stage') or '未填写'}")
    lines.append(f"- 创建时间：{meta.get('created_at')}")
    lines.append(f"- 源码 commit：{meta.get('source_commit') or '未记录'}")
    apk = meta.get("apk") or {}
    if apk:
        lines.append(f"- APK：`{apk.get('filename')}`")
        lines.append(f"- APK SHA-256：`{apk.get('sha256')}`")
        lines.append(f"- 版本：{apk.get('version_name')}（versionCode {apk.get('version_code')}）；包名：{apk.get('package')}")
        if apk.get("permissions"):
            lines.append(f"- 权限：{', '.join(apk['permissions'])}")
    else:
        lines.append("- APK：未登记")
    dev = meta.get("device") or {}
    lines.append(f"- 设备：{dev.get('code') or '未填写'} / {dev.get('model') or '未填写'} / Android {dev.get('android') or '未填写'}")
    lines.append("")
    lines.append("## 结果统计")
    lines.append("")
    lines.append("| 状态 | 数量 |")
    lines.append("| --- | --- |")
    for s in STATUSES:
        lines.append(f"| {s} | {counts[s]} |")
    lines.append("")
    lines.append("## 用例结果")
    lines.append("")
    lines.append("| 用例 | 场景 | 门槛 | 优先级 | 设备 | 结果 | 证据 | 缺陷 | 备注 |")
    lines.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- |")
    for r in rows:
        ev = r.get("evidence") or ""
        ev_links = "<br>".join(f"[{Path(x).name}]({x})" for x in ev.split(";") if x) if ev else "—"
        note = (r.get("note") or "").replace("|", "\\|").replace("\n", " ")
        lines.append(
            f"| {r['case_id']} | {r['title']} | {r['gate']} | {r['priority']} | {r.get('device') or '—'} | "
            f"**{r['status']}** | {ev_links} | {r.get('defect_id') or '—'} | {note or '—'} |"
        )
    lines.append("")
    lines.append("## 证据清单")
    lines.append("")
    if manifest:
        lines.append("| 文件 | 类型 | 用例 | 设备 | 字节 | SHA-256 | 敏感标记 |")
        lines.append("| --- | --- | --- | --- | --- | --- | --- |")
        for e in manifest:
            flags = ", ".join(e.get("sensitive_scan", {}).get("flags", [])) or "—"
            lines.append(
                f"| [{e['filename']}]({e['path']}) | {e['type']} | {e['case_id']} | {e['device']} | "
                f"{e['bytes']} | `{e['sha256']}` | {flags} |"
            )
    else:
        lines.append("尚未登记任何证据。")
    lines.append("")
    lines.append("## 签署前检查")
    lines.append("")
    lines.append("- [ ] `validate` 无错误")
    lines.append("- [ ] 所有 Pass 用例均有可追溯证据")
    lines.append("- [ ] Fail/Blocked 用例已建缺陷或写明原因")
    lines.append("- [ ] SHA256SUMS 已生成并核对")
    lines.append("- [ ] 截图/录屏/日志仅作内部证据，外发前脱敏")
    out = d / "SUMMARY.md"
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"已生成汇总：{out}")
    print(f"  Pass={counts['Pass']} Fail={counts['Fail']} Blocked={counts['Blocked']} N/A={counts['N/A']} NotRun={counts['NotRun']}")


def cmd_cases(args):
    for cid, title, gate, priority in CASES:
        print(f"{cid}\t{title}\t{gate}\t{priority}")


def build_parser():
    p = argparse.ArgumentParser(description="轻聊 Android 2.0 真机验收证据工具（本地文件操作）")
    sub = p.add_subparsers(dest="cmd", required=True)

    sp = sub.add_parser("init", help="初始化验收轮次目录与 run.json/results.csv")
    sp.add_argument("--run-id", required=True)
    sp.add_argument("--apk")
    sp.add_argument("--stage", default="rc", choices=["alpha", "beta", "rc", "release", "prep"])
    sp.add_argument("--device", help="设备代号 D1..D5（双端 D5A/D5B）")
    sp.add_argument("--device-model")
    sp.add_argument("--android")
    sp.add_argument("--device-build")
    sp.add_argument("--device-notes")
    sp.add_argument("--commit")
    sp.add_argument("--executor")
    sp.add_argument("--note")
    sp.add_argument("--force", action="store_true")
    sp.set_defaults(func=cmd_init)

    sp = sub.add_parser("set-apk", help="补录/更新 APK 元数据与 SHA256")
    sp.add_argument("--run-id", required=True)
    sp.add_argument("--apk", required=True)
    sp.set_defaults(func=cmd_set_apk)

    sp = sub.add_parser("ingest", help="按规范命名登记截图/录屏/日志/笔记")
    sp.add_argument("--run-id", required=True)
    sp.add_argument("--case", required=True)
    sp.add_argument("--device", required=True)
    sp.add_argument("--seq", required=True, type=int)
    sp.add_argument("--slug", required=True)
    sp.add_argument("--src", required=True)
    sp.add_argument("--type", choices=list(TYPES))
    sp.add_argument("--note")
    sp.add_argument("--replace", action="store_true")
    sp.set_defaults(func=cmd_ingest)

    sp = sub.add_parser("record", help="记录用例结果（Pass 需已有证据）")
    sp.add_argument("--run-id", required=True)
    sp.add_argument("--case", required=True)
    sp.add_argument("--status", required=True)
    sp.add_argument("--device")
    sp.add_argument("--note")
    sp.add_argument("--defect")
    sp.add_argument("--evidence", help="逗号分隔的轮次目录内相对路径；省略则自动关联该用例已登记证据")
    sp.add_argument("--executor")
    sp.set_defaults(func=cmd_record)

    sp = sub.add_parser("hash", help="生成轮次 SHA256SUMS")
    sp.add_argument("--run-id", required=True)
    sp.set_defaults(func=cmd_hash)

    sp = sub.add_parser("validate", help="校验命名/证据/哈希/Pass 证据关联")
    sp.add_argument("--run-id", required=True)
    sp.set_defaults(func=cmd_validate)

    sp = sub.add_parser("summary", help="生成 SUMMARY.md")
    sp.add_argument("--run-id", required=True)
    sp.set_defaults(func=cmd_summary)

    sp = sub.add_parser("cases", help="列出用例 ID")
    sp.set_defaults(func=cmd_cases)
    return p


def main():
    args = build_parser().parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
