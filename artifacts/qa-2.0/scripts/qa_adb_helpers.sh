#!/usr/bin/env bash
# 轻聊 Android 2.0 真机验收 · 可选 adb 辅助脚本（后续有 adb 环境时使用）
# 当前准备轮不执行；所有命令均需执行者显式调用。
#
# 环境变量：
#   ADB             adb 可执行文件（默认 adb）
#   ANDROID_SERIAL  多设备时指定序列号
#   PKG             包名（默认 com.lyrnox.qingliao）
#   QA_RUNS         artifacts/qa-2.0/runs 目录（默认脚本上级的 runs）
#
# 用法：scripts/qa_adb_helpers.sh <command> [args...]
set -euo pipefail

ADB="${ADB:-adb}"
SERIAL="${ANDROID_SERIAL:-}"
PKG="${PKG:-com.lyrnox.qingliao}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
QA_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
RUNS_DIR="${QA_RUNS:-$QA_ROOT/runs}"

adb_cmd() {
  if [ -n "$SERIAL" ]; then
    "$ADB" -s "$SERIAL" "$@"
  else
    "$ADB" "$@"
  fi
}

die() { echo "[错误] $*" >&2; exit 1; }
info() { echo "[信息] $*"; }

need_adb() {
  command -v "$ADB" >/dev/null 2>&1 || die "未找到 adb（$ADB）。本机 proot 当前无 adb；请在具备 adb 的宿主执行，或改用 mcp__phone__android_shell 按 DEVICE-COMMANDS.md 操作。"
}

need_run() {
  local run="$1"
  [ -n "$run" ] || die "缺少 --run-id 或 run-id 参数"
  [ -d "$RUNS_DIR/$run" ] || die "轮次不存在：$RUNS_DIR/$run（先运行 qa_evidence.py init）"
}

validate_case() { [[ "$1" =~ ^[A-F][1-9]$ ]] || die "case 需为 A1..F5：$1"; }
validate_device() { [[ "$1" =~ ^D[1-5][A-Z]?$ ]] || die "device 需为 D1..D5（双端 D5A/D5B）：$1"; }
validate_slug() { [[ "$1" =~ ^[a-z0-9]+(-[a-z0-9]+)*$ ]] || die "slug 需为小写英文/数字/连字符：$1"; }
validate_seq() { [[ "$1" =~ ^[0-9]{1,2}$ ]] && [ "$1" -ge 1 ] && [ "$1" -le 99 ] || die "seq 需为 01..99：$1"; }

cmd_check() {
  need_adb
  info "adb: $(command -v "$ADB")"
  adb_cmd version | head -2
  adb_cmd devices -l
}

cmd_meta() {
  need_adb
  adb_cmd shell getprop ro.product.model
  adb_cmd shell getprop ro.product.device
  adb_cmd shell getprop ro.build.version.release
  adb_cmd shell getprop ro.build.version.sdk
  adb_cmd shell wm size
  adb_cmd shell wm density
  adb_cmd shell settings get system font_scale
  adb_cmd shell cmd uimode night || true
  adb_cmd shell dumpsys package "$PKG" | grep -E "versionName|versionCode|firstInstallTime|lastUpdateTime" || true
}

cmd_apk_info() {
  local apk="${1:-}"
  [ -n "$apk" ] || die "用法：apk-info <APK>"
  [ -f "$apk" ] || die "APK 不存在：$apk"
  sha256sum "$apk"
  aapt dump badging "$apk" | grep -E "package:|sdkVersion|targetSdkVersion|uses-permission" || true
  if command -v apksigner >/dev/null 2>&1; then
    apksigner verify --print-certs "$apk" | head -12 || true
  fi
}

cmd_install() {
  need_adb
  local apk="${1:-}" downgrade=0
  [ -n "$apk" ] || die "用法：install <APK> [--downgrade]"
  [ -f "$apk" ] || die "APK 不存在：$apk"
  if [ "${2:-}" = "--downgrade" ]; then downgrade=1; fi
  if [ "$downgrade" = "1" ]; then
    adb_cmd install -r -d "$apk"
  else
    adb_cmd install -r "$apk"
  fi
  adb_cmd shell dumpsys package "$PKG" | grep -E "versionName|versionCode" || true
}

cmd_launch() {
  need_adb
  adb_cmd shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
  info "已发送启动 Intent：$PKG"
}

cmd_deeplink() {
  need_adb
  local room="${1:-}"
  [ -n "$room" ] || die "用法：deeplink <ROOM_ID>"
  adb_cmd shell am start -a android.intent.action.VIEW -d "https://chat.lyrnox.com/?room=${room}"
}

cmd_screenshot() {
  need_adb
  # screenshot <run-id> <device> <case> <seq> <slug>
  local run="${1:-}" device="${2:-}" case_id="${3:-}" seq="${4:-}" slug="${5:-}"
  [ -n "$slug" ] || die "用法：screenshot <run-id> <device> <case> <seq> <slug>"
  need_run "$run"; validate_device "$device"; validate_case "$case_id"; validate_seq "$seq"; validate_slug "$slug"
  local dir="$RUNS_DIR/$run/screenshots"
  local dest="$dir/${run}_${device}_${case_id}_$(printf '%02d' "$seq")_${slug}.png"
  [ ! -e "$dest" ] || die "目标已存在：$dest"
  mkdir -p "$dir"
  adb_cmd exec-out screencap -p > "$dest"
  [ -s "$dest" ] || die "截图失败或为空：$dest"
  info "已保存：$dest"
  sha256sum "$dest"
}

cmd_logcat_start() {
  need_adb
  adb_cmd logcat -c
  info "logcat 已清空"
}

cmd_logcat_stop() {
  need_adb
  # logcat-stop <run-id> <device> <case> <seq> <slug>
  local run="${1:-}" device="${2:-}" case_id="${3:-}" seq="${4:-}" slug="${5:-}"
  [ -n "$slug" ] || die "用法：logcat-stop <run-id> <device> <case> <seq> <slug>"
  need_run "$run"; validate_device "$device"; validate_case "$case_id"; validate_seq "$seq"; validate_slug "$slug"
  local dir="$RUNS_DIR/$run/logs"
  local dest="$dir/${run}_${device}_${case_id}_$(printf '%02d' "$seq")_${slug}.txt"
  [ ! -e "$dest" ] || die "目标已存在：$dest"
  mkdir -p "$dir"
  adb_cmd logcat -d -v threadtime -t 2000 > "$dest"
  [ -s "$dest" ] || die "日志为空：$dest"
  info "已保存：$dest"
}

cmd_rotate() {
  need_adb
  case "${1:-}" in
    portrait)
      adb_cmd shell settings put system accelerometer_rotation 0
      adb_cmd shell settings put system user_rotation 0
      ;;
    landscape)
      adb_cmd shell settings put system accelerometer_rotation 0
      adb_cmd shell settings put system user_rotation 1
      ;;
    auto)
      adb_cmd shell settings put system accelerometer_rotation 1
      ;;
    *) die "用法：rotate portrait|landscape|auto" ;;
  esac
  info "旋转已设置：$1"
}

cmd_dark() {
  need_adb
  case "${1:-}" in
    on) adb_cmd shell cmd uimode night yes ;;
    off) adb_cmd shell cmd uimode night no ;;
    auto) adb_cmd shell cmd uimode night auto ;;
    *) die "用法：dark on|off|auto" ;;
  esac
  info "系统深色模式已设置：$1"
}

cmd_airplane() {
  need_adb
  case "${1:-}" in
    on) adb_cmd shell cmd connectivity airplane-mode enable ;;
    off) adb_cmd shell cmd connectivity airplane-mode disable ;;
    *) die "用法：airplane on|off" ;;
  esac
  info "飞行模式已设置：$1"
}

cmd_font_scale() {
  need_adb
  local v="${1:-}"
  [ -n "$v" ] || die "用法：font-scale <1.0|2.0>"
  adb_cmd shell settings put system font_scale "$v"
  info "字体缩放已设置：$v（测完恢复 1.0）"
}

cmd_density() {
  need_adb
  local dpi="${1:-}"
  [ -n "$dpi" ] || die "用法：density <DPI>（先运行 density-show 记录原值；测完 density-reset）"
  adb_cmd shell wm density "$dpi"
  info "wm density 已设为 $dpi（模拟宽屏时在备注注明）"
}

cmd_density_show() {
  need_adb
  adb_cmd shell wm size
  adb_cmd shell wm density
}

cmd_density_reset() {
  need_adb
  adb_cmd shell wm density reset
  info "wm density 已恢复默认"
}

cmd_force_stop() {
  need_adb
  adb_cmd shell am force-stop "$PKG"
  info "已 force-stop：$PKG"
}

cmd_am_kill() {
  need_adb
  adb_cmd shell am kill "$PKG"
  sleep 1
  if adb_cmd shell pidof "$PKG" | grep -q .; then
    info "进程仍在运行（am kill 只杀后台进程；确认应用已退后台）"
  else
    info "进程已结束"
  fi
}

cmd_pid() {
  need_adb
  adb_cmd shell pidof "$PKG" || info "进程不存在"
}

cmd_prefs_dump() {
  need_adb
  # prefs-dump <run-id> <device> <case> <seq> <slug>
  local run="${1:-}" device="${2:-}" case_id="${3:-}" seq="${4:-}" slug="${5:-}"
  [ -n "$slug" ] || die "用法：prefs-dump <run-id> <device> <case> <seq> <slug>"
  need_run "$run"; validate_device "$device"; validate_case "$case_id"; validate_seq "$seq"; validate_slug "$slug"
  local dir="$RUNS_DIR/$run/notes"
  local dest="$dir/${run}_${device}_${case_id}_$(printf '%02d' "$seq")_${slug}.json"
  [ ! -e "$dest" ] || die "目标已存在：$dest"
  mkdir -p "$dir"
  {
    echo "{\"captured_at\":\"$(date -Iseconds)\",\"package\":\"$PKG\",\"files\":{"
    local first=1 f
    for f in qingliao_conversations.xml qingliao_app.xml qingliao_auth.xml; do
      local content
      if content="$(adb_cmd shell run-as "$PKG" cat "shared_prefs/$f" 2>/dev/null)"; then
        [ "$first" = "1" ] || echo ","
        first=0
        printf '"%s":%s' "$f" "$(printf '%s' "$content" | python3 -c 'import json,sys; print(json.dumps(sys.stdin.read()))')"
      fi
    done
    echo "}}"
  } > "$dest"
  [ -s "$dest" ] || die "导出失败（release 构建 run-as 不可用？）"
  info "已保存（内部敏感，勿外发）：$dest"
}

cmd_help() {
  cat <<'EOF'
轻聊 Android 2.0 真机验收 · adb 辅助脚本

用法：qa_adb_helpers.sh <command> [args...]
命令：
  check                                          检查 adb 与设备
  meta                                           打印设备/包版本基线
  apk-info <APK>                                 打印 APK SHA-256 / badging / 证书
  install <APK> [--downgrade]                    覆盖安装（-r；降级加 --downgrade）
  launch                                         启动应用
  deeplink <ROOM_ID>                             打开 https://chat.lyrnox.com/?room=<id>
  screenshot <run> <device> <case> <seq> <slug>  截图并规范命名到 runs/<run>/screenshots
  logcat-start                                   清空 logcat
  logcat-stop <run> <device> <case> <seq> <slug> 导出 logcat 到 runs/<run>/logs
  rotate portrait|landscape|auto                 旋转锁定/自动旋转
  dark on|off|auto                               系统深色模式
  airplane on|off                                飞行模式
  font-scale <float>                             字体缩放（测完恢复 1.0）
  density-show / density <DPI> / density-reset   宽屏模拟（密度）
  force-stop / am-kill / pid                     杀进程/查进程
  prefs-dump <run> <device> <case> <seq> <slug>  导出 prefs（仅 debug 构建，内部敏感）

说明：本脚本不自动判断 Pass/Fail；结果用 qa_evidence.py record 记录。
EOF
}

main() {
  local cmd="${1:-help}"
  shift || true
  case "$cmd" in
    check) cmd_check "$@" ;;
    meta) cmd_meta "$@" ;;
    apk-info) cmd_apk_info "$@" ;;
    install) cmd_install "$@" ;;
    launch) cmd_launch "$@" ;;
    deeplink) cmd_deeplink "$@" ;;
    screenshot) cmd_screenshot "$@" ;;
    logcat-start) cmd_logcat_start "$@" ;;
    logcat-stop) cmd_logcat_stop "$@" ;;
    rotate) cmd_rotate "$@" ;;
    dark) cmd_dark "$@" ;;
    airplane) cmd_airplane "$@" ;;
    font-scale) cmd_font_scale "$@" ;;
    density-show) cmd_density_show "$@" ;;
    density) cmd_density "$@" ;;
    density-reset) cmd_density_reset "$@" ;;
    force-stop) cmd_force_stop "$@" ;;
    am-kill) cmd_am_kill "$@" ;;
    pid) cmd_pid "$@" ;;
    prefs-dump) cmd_prefs_dump "$@" ;;
    help|-h|--help) cmd_help ;;
    *) die "未知命令：$cmd（用 help 查看）" ;;
  esac
}

main "$@"
