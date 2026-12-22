#!/usr/bin/env bash
# UI screenshot walk for ClariStatus on a budget-phone emulator profile.
# Called by .github/workflows/android-emulator-ui-check.yml as a single
# line (the android-emulator-runner action runs its `script:` input line
# by line in separate shells, so the whole walk lives in this file).
#
# Honest scope: without a picked video the app only exposes the home
# screen (target home + pinned Quick Post) and the linking dialog
# or system picker Quick Post opens. The editor
# card, trim dialog and companion send dialog all require a selected
# video, so the walk makes ONE best-effort attempt with a generated
# test clip pushed to the device; if the editor is not reached it logs
# that plainly instead of faking steps.
APK=android/app/build/outputs/apk/debug/app-debug.apk
mkdir -p emulator_screenshots emulator_dumps
LOG=nav_log.txt
: > "$LOG"
log() { echo "$1" | tee -a "$LOG"; }

# Resolve the applicationId from the built APK itself. The debug
# suffix differs per branch (".debug" on main, ".combined" on the
# combined-post stack), so hardcoding the package silently launches
# nothing and the walk photographs the launcher. Fail hard if the
# package cannot be read from the APK.
resolve_pkg() {
  if [ ! -f "$APK" ]; then
    log "ERROR: APK not found at $APK"
    return 1
  fi
  local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  # Candidate tools, most preferred first: PATH, then SDK locations.
  # Try each until one yields a valid package, so a broken tool on
  # PATH cannot mask a working one in the SDK.
  local candidates=() cand tool
  for cand in apkanalyzer aapt2 aapt; do
    command -v "$cand" >/dev/null 2>&1 && candidates+=("$cand")
  done
  if [ -n "$sdk" ]; then
    cand=$(ls "$sdk"/build-tools/*/aapt2 "$sdk"/build-tools/*/aapt 2>/dev/null | sort -V | tail -1)
    [ -n "$cand" ] && candidates+=("$cand")
    cand=$(ls "$sdk"/cmdline-tools/*/bin/apkanalyzer "$sdk"/tools/bin/apkanalyzer 2>/dev/null | sort -V | tail -1)
    [ -n "$cand" ] && candidates+=("$cand")
  fi
  if [ "${#candidates[@]}" -eq 0 ]; then
    log "ERROR: no apkanalyzer/aapt2/aapt found to read package from $APK"
    return 1
  fi
  for tool in "${candidates[@]}"; do
    case "$(basename "$tool")" in
      apkanalyzer) PKG=$("$tool" manifest application-id "$APK" 2>/dev/null | tr -d '[:space:]') ;;
      *) PKG=$("$tool" dump badging "$APK" 2>/dev/null | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -1) ;;
    esac
    if printf '%s' "$PKG" | grep -qE '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$'; then
      log "Resolved package from APK badging ($tool): $PKG"
      return 0
    fi
    log "Package lookup via $tool failed (got '$PKG') — trying next tool"
  done
  log "ERROR: could not resolve a valid package from $APK"
  return 1
}
PKG=""
resolve_pkg || exit 1

shot() {
  dismiss_anr || true
  adb exec-out screencap -p > "emulator_screenshots/$1.png" 2>/dev/null
  log "SHOT $1"
}

dumpwin() {
  adb shell uiautomator dump /sdcard/dump.xml >/dev/null 2>&1
  adb exec-out cat /sdcard/dump.xml > "emulator_dumps/$1.xml" 2>/dev/null
}

grab_dump() {
  adb shell uiautomator dump /sdcard/dump.xml >/dev/null 2>&1
  adb exec-out cat /sdcard/dump.xml > /tmp/dump.xml 2>/dev/null
}

# The emulator's Pixel Launcher / System UI can ANR under load,
# covering a rendered home; the dump then contains only the ANR
# window, so wait_for_app never sees Quick Post (run 49239434458).
# Tapping "Wait" forever never clears a wedged launcher, so for
# those two owners tap "Close app" instead — emulator-only, the
# launcher restarts and the app underneath is revealed. A
# ClariStatus ANR is never dismissed: it fails hard (wait_for_app
# checks for it explicitly). Unknown owners keep the old "Wait".
dismiss_anr() {
  local attempt=0
  while [ $attempt -lt 3 ]; do
    grab_dump
    if grep -q "ClariStatus isn't responding\|$PKG isn't responding" /tmp/dump.xml 2>/dev/null; then
      log "APP ANR (ClariStatus) — not dismissing, failing hard"
      return 1
    elif grep -q "Pixel Launcher isn't responding\|System UI isn't responding" /tmp/dump.xml 2>/dev/null; then
      log "Launcher/SystemUI ANR dialog present — tapping Close app (attempt $((attempt + 1)))"
      tap_text "Close app" || tap_text "Wait" || true
      sleep 3
      attempt=$((attempt + 1))
    elif grep -q "isn't responding" /tmp/dump.xml 2>/dev/null; then
      log "ANR dialog present (unknown owner) — tapping Wait (attempt $((attempt + 1)))"
      tap_text "Wait" || true
      sleep 3
      attempt=$((attempt + 1))
    else
      return 0
    fi
  done
  log "ANR dialog still present after 3 dismiss attempts"
  return 1
}

# First launch on API 33+ asks for POST_NOTIFICATIONS over the app.
# Decline it so it never covers a screenshot.
dismiss_permission() {
  grab_dump
  if grep -q "send you notifications" /tmp/dump.xml 2>/dev/null; then
    log "Notification permission dialog present — tapping Don't allow"
    tap_text "Don't allow" || tap_text "Don’t allow" || true
    sleep 2
  fi
}

# Exactly-once proof for first-open onboarding + risk notice
# (Lucy/Jarvis spec, #101): on fresh data the Welcome step is
# REQUIRED with NO "I understand" reachable on it; the walk scrolls
# the welcome, taps Continue, then the complete warning (first AND
# last sentence) + "I understand" are REQUIRED on the risk-only step
# before tapping it. Then after
# acknowledging, a force-stop/reopen must NOT show it again, with no
# auto-dismiss anywhere that could mask a repeat. Once acknowledged,
# wait_for_app asserts absence on every poll, so a reappearance in
# any later leg (font130, dark, ...) also fails the walk hard.
RISK_ACKED=""
risk_notice_present() {
  grep -q "Use at your own risk" /tmp/dump.xml 2>/dev/null
}
assert_risk_notice_absent() {
  grab_dump
  if grep -q "Welcome to ClariStatus" /tmp/dump.xml 2>/dev/null; then
    shot 00_welcome_reappeared
    dumpwin 00_welcome_reappeared
    log "WALK FAILED: Welcome dialog present after acknowledgement"
    exit 1
  fi
  if risk_notice_present; then
    shot 00_risk_notice_reappeared
    dumpwin 00_risk_notice_reappeared
    log "WALK FAILED: first-run risk notice present after acknowledgement"
    exit 1
  fi
}
prove_risk_notice_exactly_once() {
  local i=0
  # Fresh data is guaranteed by the pm clear before first launch.
  while [ $i -lt 18 ]; do
    dismiss_anr || true
    dismiss_permission
    grab_dump
    if grep -q "Welcome to ClariStatus" /tmp/dump.xml 2>/dev/null; then break; fi
    log "waiting for first-open Welcome dialog (attempt $i)"
    sleep 5
    i=$((i + 1))
  done
  if ! grep -q "Welcome to ClariStatus" /tmp/dump.xml 2>/dev/null; then
    shot 00_first_run_risk_missing
    dumpwin 00_first_run_risk_missing
    log "WALK FAILED: Welcome dialog not shown on fresh data"
    exit 1
  fi
  # Acknowledgment must not be reachable before the warning is shown.
  if grep -q "I understand" /tmp/dump.xml 2>/dev/null; then
    shot 00_first_run_risk_missing
    dumpwin 00_first_run_risk_missing
    log "WALK FAILED: I understand reachable on Welcome step before risk notice"
    exit 1
  fi
  shot 00_first_run_welcome
  dumpwin 00_first_run_welcome
  # Scroll the welcome content to its end before continuing, so the
  # capture proves the sections were traversed, not skipped unseen.
  adb shell input swipe 360 850 360 450 300
  sleep 2
  adb shell input swipe 360 850 360 450 300
  sleep 2
  shot 00_first_run_welcome_scrolled
  dumpwin 00_first_run_welcome_scrolled
  if ! tap_text "Continue"; then
    log "WALK FAILED: Continue not tappable on Welcome step"
    exit 1
  fi
  sleep 2
  grab_dump
  if ! risk_notice_present; then
    shot 00_first_run_risk_missing
    dumpwin 00_first_run_risk_missing
    log "WALK FAILED: risk notice not shown after Continue"
    exit 1
  fi
  # Complete warning: first and last sentences both in the dump
  # before any acknowledgment tap.
  if ! grep -q "secondary number is strongly recommended" /tmp/dump.xml 2>/dev/null; then
    shot 00_first_run_risk_missing
    dumpwin 00_first_run_risk_missing
    log "WALK FAILED: complete risk warning not captured (last sentence missing)"
    exit 1
  fi
  if ! grep -q "I understand" /tmp/dump.xml 2>/dev/null; then
    shot 00_first_run_risk_missing
    dumpwin 00_first_run_risk_missing
    log "WALK FAILED: risk notice shown without I understand button"
    exit 1
  fi
  shot 00_first_run_risk
  dumpwin 00_first_run_risk
  log "RISK_NOTICE_FRESH=1 Welcome scrolled, Continue, complete warning + I understand on risk-only step"
  if ! tap_text "I understand"; then
    log "WALK FAILED: I understand not tappable on risk notice"
    exit 1
  fi
  sleep 2
  assert_risk_notice_absent
  RISK_ACKED=1
  # Force-stop and reopen with NO auto-dismiss: wait_for_app now
  # asserts the notice is absent instead of tapping it away.
  adb shell am force-stop "$PKG"
  sleep 2
  if ! launch_app; then
    shot 00_risk_reopen_launch_failed
    dumpwin 00_risk_reopen_launch_failed
    log "WALK FAILED: could not relaunch $PKG for risk-notice reopen check"
    exit 1
  fi
  sleep 7
  if ! wait_for_app; then
    shot 00_risk_reopen_not_ready
    dumpwin 00_risk_reopen_not_ready
    log "WALK FAILED: app not ready on reopen after risk acknowledgement"
    exit 1
  fi
  assert_risk_notice_absent
  shot 00b_risk_absent_reopen
  dumpwin 00b_risk_absent_reopen
  if grep -q "Welcome to ClariStatus\|Use at your own risk\|I understand" emulator_dumps/00b_risk_absent_reopen.xml 2>/dev/null; then
    log "WALK FAILED: Welcome/risk notice in reopen dump after acknowledgement"
    exit 1
  fi
  log "RISK_NOTICE_EXACTLY_ONCE=1 fresh shown, acknowledged, absent after force-stop/reopen"
  # A true r21 -> new-build upgrade (no data clear) cannot be scripted
  # in this walk: the walk APK is debug-signed while r21 carries the
  # persistent release signature, and no r21 APK is present in CI, so
  # an in-place upgrade install would be rejected. Flag it plainly
  # for phone proof instead of simulating it.
  log "RISK_NOTICE_R21_UPGRADE=PHONE_PROOF_REQUIRED debug-signed walk APK + no r21 APK in CI; verify first launch upgrading from r21 without clearing data on a phone"
}

# Is our activity the resumed one? Used to tell "app never came to
# the foreground" (relaunch) apart from "app foreground but home
# text not rendered yet" (keep waiting).
app_foreground() {
  adb shell dumpsys activity activities 2>/dev/null \
    | grep -E "topResumedActivity|ResumedActivity" \
    | grep -q "$PKG"
}

# Wait until the home screen's own text is visible (up to ~90s):
# the Variant A "Quick Post" pill. (The old "Select Video from
# Gallery|Quick Convert" wait went stale when Variant A renamed the
# entry point, and the walk timed out photographing a healthy home.)
# A single am start can be dropped while the system is churning
# through a global config change (the font_scale leg) on this 2 GB
# emulator, leaving the launcher in front for the whole wait. So if
# the app is not foreground, relaunch every ~15s instead of only
# photographing the launcher. Still fail hard if Quick Post never
# shows: retries never turn a genuine non-start into a pass.
wait_for_app() {
  local i=0 fg
  while [ $i -lt 18 ]; do
    dismiss_anr || true
    dismiss_permission
    # Never auto-dismiss the risk notice: after acknowledgement its
    # reappearance is an exactly-once failure, not something to tap
    # away. (Before acknowledgement wait_for_app is not used; the
    # explicit proof runs first.)
    if [ -n "$RISK_ACKED" ]; then assert_risk_notice_absent; fi
    grab_dump
    if grep -q "ClariStatus isn't responding\|$PKG isn't responding" /tmp/dump.xml 2>/dev/null; then
      log "APP ANR (ClariStatus) — failing hard"; return 1
    fi
    if grep -q "Quick Post" /tmp/dump.xml 2>/dev/null; then
      if grep -q "isn't responding" /tmp/dump.xml 2>/dev/null; then
        if grep -q "Pixel Launcher isn't responding\|System UI isn't responding" /tmp/dump.xml 2>/dev/null; then
          log "APP READY after ${i}x5s (launcher/SystemUI ANR exempt)"
        else
          log "ANR owner unattributable/other — not ready, keep waiting"
        fi
      else
        log "APP READY after ${i}x5s"
        return 0
      fi
      if grep -q "Pixel Launcher isn't responding\|System UI isn't responding" /tmp/dump.xml 2>/dev/null; then return 0; fi
    fi
    if app_foreground; then fg=yes; else fg=no; fi
    log "wait_for_app attempt $i: home (Quick Post) not visible, foreground=$fg pid=$(adb shell pidof "$PKG" 2>/dev/null | tr -d '\r')"
    if [ "$fg" = "no" ] && [ $((i % 3)) -eq 2 ] \
       && ! grep -q "isn't responding" /tmp/dump.xml 2>/dev/null \
       && ! grep -q "send you notifications" /tmp/dump.xml 2>/dev/null; then
      log "app not foreground — relaunching $PKG (attempt $i)"
      launch_app || log "relaunch attempt $i reported an error — still waiting"
    fi
    sleep 5
    i=$((i + 1))
  done
  log "APP NOT READY after 90s — failing the walk (package $PKG never showed Quick Post)"
  return 1
}

# Launch the app, logging the resolved package and the am start
# result. adb shell exits 0 even when am reports an error (e.g. the
# component does not exist), so inspect the output text too.
# -W waits for the launch to complete so the log carries the real
# outcome; clear-top/single-top brings an existing instance forward
# instead of stacking a second MainActivity on relaunch.
launch_app() {
  local out
  out=$(adb shell am start -W --activity-clear-top --activity-single-top -n "$PKG/com.claristatus.app.MainActivity" 2>&1)
  log "am start $PKG/com.claristatus.app.MainActivity -> $out"
  case "$out" in
    *Error*|*error*) log "ERROR: am start failed for $PKG"; return 1 ;;
  esac
  return 0
}

# Tap the first on-screen element whose text or content-desc equals
# (or starts with) the given label. Logs HIT/MISS.
tap_text() {
  local label="$1"
  grab_dump
  local coords
  coords=$(python3 - "$label" <<'PYEOF'
import re, sys
label = sys.argv[1]
try:
    xml = open('/tmp/dump.xml', encoding='utf-8', errors='ignore').read()
except Exception:
    sys.exit(1)
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    t = re.search(r'text="([^"]*)"', tag)
    d = re.search(r'content-desc="([^"]*)"', tag)
    name = (t.group(1) if t else '') or (d.group(1) if d else '')
    if name == label or name.startswith(label):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if b:
            x = (int(b.group(1)) + int(b.group(3))) // 2
            y = (int(b.group(2)) + int(b.group(4))) // 2
            print(f"{x} {y}")
            sys.exit(0)
sys.exit(1)
PYEOF
  )
  if [ -n "$coords" ]; then
    adb shell input tap $coords
    log "TAP_TEXT '$label' -> $coords"
    sleep 2
    return 0
  fi
  log "MISS tap_text '$label'"
  return 1
}

# wm size prints "Physical size: 1080x2400" before "Override size:
# 720x1280"; taking the first match made tap_frac compute taps in the
# physical frame while input lands in the override frame, so the
# editor-picker tile tap fell below the tile (run 49459994554).
screen_size() {
  local out
  out=$(adb shell wm size 2>/dev/null | tr -d '\r')
  printf '%s\n' "$out" | grep -i 'Override size' | grep -oE '[0-9]+x[0-9]+' | head -1
  printf '%s\n' "$out" | grep -oE '[0-9]+x[0-9]+' | head -1
}
screen_w() { screen_size | head -1 | cut -dx -f1; }
screen_h() { screen_size | head -1 | cut -dx -f2; }

tap_frac() {
  local w h
  w=$(screen_w); h=$(screen_h)
  local x=$(( w * $1 / 1000 )) y=$(( h * $2 / 1000 ))
  adb shell input tap $x $y
  log "TAP_FRAC $1,$2 -> $x,$y (screen ${w}x${h})"
  sleep 2
}

back() { adb shell input keyevent 4; sleep 2; }

# Tap the Quick Post pill by its text node. No coordinate fallback:
# the old tap_frac 500 930 landed low on the screen, which on the
# Variant A home is the tab bar / clipped card row, not the entry
# point — a blind tap there photographs the wrong screen and calls
# it a walk. Fail hard instead so a missing pill is a red walk.
tap_quick_post() {
  if tap_text "Quick Post"; then
    return 0
  fi
  shot 00_quick_post_miss
  dumpwin 00_quick_post_miss
  log "WALK FAILED: Quick Post not tappable on home"
  exit 1
}

# ---------------------------------------------------------------- walk
adb install -r "$APK" 2>&1 | tee -a "$LOG"

# Budget-phone screen: force a small 720x1280 frame at density 320 for
# the whole walk (the emulator itself is also capped at 2048 MB RAM
# via the workflow's emulator-options).
adb shell wm size 720x1280
adb shell wm density 320

# Best-effort test clip for the bonus editor attempt (see header).
VIDEO_PUSHED=0
if command -v ffmpeg >/dev/null 2>&1; then
  if ffmpeg -y -v error -f lavfi -i testsrc=duration=8:size=720x1280:rate=30 \
       -f lavfi -i sine=frequency=440:duration=8 \
       -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest /tmp/claristatus_test.mp4; then
    adb shell mkdir -p /sdcard/DCIM/Camera /sdcard/Movies
    adb push /tmp/claristatus_test.mp4 /sdcard/DCIM/Camera/claristatus_test.mp4 >/dev/null 2>&1
    adb push /tmp/claristatus_test.mp4 /sdcard/Movies/claristatus_test.mp4 >/dev/null 2>&1
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
      -d file:///sdcard/DCIM/Camera/claristatus_test.mp4 >/dev/null 2>&1 || true
    adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null 2>&1 || true
    adb shell cmd media_session list-sessions >/dev/null 2>&1 || true
    sleep 8
    adb shell content query --uri content://media/external/video/media --projection _display_name 2>/dev/null | tee -a "$LOG" || true
    VIDEO_PUSHED=1
    log "Test clip generated and pushed (media scan requested)"
  else
    log "ffmpeg present but clip generation failed — bonus editor attempt skipped"
  fi
else
  log "ffmpeg not available on runner — bonus editor attempt skipped"
fi

# ---- Launch & home screen (shot names keep the 01-08 numbering) ----
# Guarantee fresh data for the risk-notice exactly-once proof, even
# if this emulator previously ran the app (install -r keeps data).
log "pm clear $PKG -> $(adb shell pm clear "$PKG" 2>&1 | tr -d '\r')"
if ! launch_app; then
  shot 00_launch_failed
  dumpwin 00_launch_failed
  log "WALK FAILED: could not launch $PKG"
  exit 1
fi
sleep 7
prove_risk_notice_exactly_once
if ! wait_for_app; then
  shot 00_app_not_ready
  dumpwin 00_app_not_ready
  log "WALK FAILED: app never became ready"
  exit 1
fi
dismiss_permission
shot 01_picker
dumpwin 01_picker

# Inspect recent projects and return to the top for Quick Post.
adb shell input swipe 360 880 360 480 300
sleep 2
shot 01b_home_scrolled
dumpwin 01b_home_scrolled
if cmp -s emulator_dumps/01_picker.xml emulator_dumps/01b_home_scrolled.xml; then
  echo "HOME_SCROLLED=0 (01b dump identical to 01)"
else
  echo "HOME_SCROLLED=1"
fi
adb shell input swipe 360 480 360 880 300
sleep 2

# ---- View all tools sheet (5 main + View all, no cut-off row) ----
if tap_text "View all"; then
  sleep 2; shot 01c_all_tools; dumpwin 01c_all_tools
  if grep -q "All tools" emulator_dumps/01c_all_tools.xml && grep -q "Audio tools" emulator_dumps/01c_all_tools.xml; then
    log "VIEW_ALL_TOOLS=1"
  else
    log "VIEW_ALL_TOOLS=0"
  fi
  back; sleep 2
else
  log "VIEW_ALL_TOOLS=0 (tile not tappable)"
fi
# Hero exacts on home dump
for label in "Quick Post" "Advanced Editor" "Edit photo"; do
  grep -q "$label" emulator_dumps/01_picker.xml && log "HOME_LABEL $label=1" || log "HOME_LABEL $label=0"
done
grep -q "Ready when you are" emulator_dumps/01_picker.xml && log "HOME_READY_TEXT=1" || log "HOME_READY_TEXT=0"

# The emulator workflow omits the WhatsApp .so. Drive only the UI phase,
# through private app storage. No phone, real login, post or logout.
walk_phase() {
  log "UI_FIXTURE phase=$1"
  printf '%s' "$1" | adb shell -T run-as "$PKG" sh -c "'cat > files/connection-walk.tmp && mv files/connection-walk.tmp files/connection-walk'" || exit 1
  sleep 2
}
require_ui() {
  local attempt
  for attempt in 1 2 3 4; do
    grab_dump
    if grep -Fq "$1" /tmp/dump.xml; then return 0; fi
    sleep 2
  done
  log "WALK FAILED: missing $1"
  shot 02_fixture_miss
  dumpwin 02_fixture_miss
  exit 1
}
no_logout() {
  if grep -Fq "Logout / re-link" /tmp/dump.xml; then
    log "WALK FAILED: logout shown for an unlinked session"
    exit 1
  fi
}
require_ui "Link WhatsApp"
require_ui "Advanced Editor"
require_ui "Edit photo"
tap_quick_post
require_ui "Start pairing"
shot 02_link_whatsapp
dumpwin 02_link_whatsapp
back
require_ui "Quick Post"
walk_phase connected
require_ui "Quick Post"
shot 03_picker_after_back
log "UI_FIXTURE cancel returned home without picker"
walk_phase not-started
require_ui "Link WhatsApp"
tap_quick_post
require_ui "Start pairing"
walk_phase connected
sleep 3
dismiss_anr
shot 03a_fixture_picker
dumpwin 03a_fixture_picker
if ! adb shell dumpsys activity activities | grep -iE 'ResumedActivity|topResumedActivity' | grep -iqE 'photopicker|documentsui|providers.media'; then
  log "WALK FAILED: expected system picker after Quick Post linking"
  exit 1
fi
back
require_ui "Quick Post"
shot 03b_fixture_linked_home
walk_phase not-started
require_ui "Link WhatsApp"
tap_text "Settings" || exit 1
require_ui "Link WhatsApp"
no_logout
shot 03c_fixture_unlinked_settings
tap_text "Link WhatsApp" || exit 1
require_ui "Start pairing"
walk_phase connected
require_ui "Logout / re-link"
shot 03d_fixture_linked_settings
dumpwin 03d_fixture_linked_settings
log "UI_FIXTURE Settings pairing stayed on Settings"
tap_text "Logout / re-link" || exit 1
require_ui "Logout / re-link WhatsApp?"
shot 07c_logout_confirm
dumpwin 07c_logout_confirm
log "LOGOUT_CONFIRM=1"
tap_text "Cancel" || exit 1
require_ui "Logout / re-link"
walk_phase stream-replaced
require_ui "Session replaced"
require_ui "Connection help"
no_logout
shot 03e_fixture_recovery_settings
dumpwin 03e_fixture_recovery_settings
tap_text "Connection help" || exit 1
require_ui "Another session took over"
shot 03f_fixture_recovery_help
back
walk_phase disconnected
require_ui "Resuming"
no_logout
shot 03g_fixture_resuming
walk_phase not-started
require_ui "Link WhatsApp"
back
if ! app_foreground; then launch_app || exit 1; fi
wait_for_app || exit 1

# A generated video is the only fixture. Never touch Post HD or a recipient.
pick_recent_video() {
  local prefix="$1" coords
  [ "$VIDEO_PUSHED" = "1" ] || { log "QUICK_EDIT_$prefix=0 no fixture"; return 1; }
  tap_quick_post
  sleep 3
  # First Recent thumbnail centre (below picker header; ~180,730 on
  # the 720x1280 walk frame). Wait for grid to render first.
  sleep 3
  shot ${prefix}_picker_grid; dumpwin ${prefix}_picker_grid
  # Tap centre of first clickable video thumbnail from dump bounds
  # (screen size reporting is unreliable on this emulator profile).
  grab_dump
  coords=$(python3 - <<'PYEOF'
import re, sys
xml = open('/tmp/dump.xml', encoding='utf-8', errors='ignore').read()
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    d = re.search(r'content-desc="([^"]*)"', tag)
    if d and d.group(1).startswith('Video taken'):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if b:
            print((int(b.group(1))+int(b.group(3)))//2, (int(b.group(2))+int(b.group(4)))//2)
            sys.exit(0)
sys.exit(1)
PYEOF
  )
  if [ -n "$coords" ]; then adb shell input tap $coords; log "TAP thumbnail bounds centre -> $coords"; sleep 2; else log "MISS thumbnail node"; tap_frac 164 760; fi
  sleep 4
  grab_dump
  if ! grep -q "Basic edit" /tmp/dump.xml; then
    log "QUICK_EDIT_$prefix=0 no preview"
    back
    return
  fi
}

# On this 320 dpi profile, 48 dp is 96 px and navigation starts at y=1232.
# Require the complete 58 dp action and keep all four portrait rows visible.
check_quality() {
  python3 - "emulator_dumps/$1.xml" <<'PYEOF'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1])
for label in ("Classic", "Standard", "High", "Maximum", "Done"):
    target = next(n for n in root.iter("node") if n.get("clickable") == "true"
                  and any(t.get("text") == label for t in n.iter("node")))
    x, y, right, bottom = map(int, re.findall(r"[0-9]+", target.get("bounds")))
    assert right - x >= 96 and bottom - y >= (116 if label == "Done" else 96), label
    assert y >= 44 and bottom <= 1232, label
PYEOF
}

walk_quick_edit() {
  local prefix="$1" tool
  pick_recent_video "$prefix" || return 1
  EDITOR_REACHED=1
  shot "${prefix}_entry"; dumpwin "${prefix}_entry"
  if tap_text "Classic"; then
    shot "${prefix}_quality"; dumpwin "${prefix}_quality"
    check_quality "${prefix}_quality" || { log "QUALITY_$prefix=0 clipped"; exit 1; }
    tap_text "Done" || exit 1
  else
    exit 1
  fi
  tap_text "Basic edit" || { log "QUICK_EDIT_$prefix=0 entry"; back; return; }
  # Trim is the initial panel. A prefix tap on "Trim" also matches the range slider.
  shot "${prefix}_Trim"; dumpwin "${prefix}_Trim"
  for tool in Text Filter Speed Music; do
    tap_text "$tool" || { log "QUICK_EDIT_$prefix=0 missing $tool"; back; back; return; }
    if [ "$tool" = "Filter" ]; then tap_text "Warm" || log "MISS Warm"; fi
    if [ "$tool" = "Speed" ]; then tap_text "2×" || log "MISS double speed"; fi
    sleep 2
    shot "${prefix}_$tool"; dumpwin "${prefix}_$tool"
    if [ "$tool" = "Music" ]; then
      tap_text "＋ Music" || { log "Missing Music option"; exit 1; }
      sleep 1
      shot "${prefix}_music_page"; dumpwin "${prefix}_music_page"
      grep -q "Song or artist" "emulator_dumps/${prefix}_music_page.xml" || exit 1
      grep -q "Downloaded" "emulator_dumps/${prefix}_music_page.xml" || exit 1
      grep -q "Local" "emulator_dumps/${prefix}_music_page.xml" || exit 1
      back
    fi
  done
  back
  # Require a rendered frame of the edited snapshot, not just an enabled button.
  for attempt in $(seq 1 10); do
    grab_dump
    grep -q 'content-desc="Edited video"' /tmp/dump.xml && break
    sleep 1
  done
  shot "${prefix}_back"; dumpwin "${prefix}_back"
  if grep -q "Edit again" "emulator_dumps/${prefix}_back.xml" && tap_text "Discard edits"; then
    shot "${prefix}_discard"; dumpwin "${prefix}_discard"
    if grep -q "Discard all edits" "emulator_dumps/${prefix}_discard.xml" && tap_text "Discard edits"; then
      grab_dump
      if grep -q "Basic edit" /tmp/dump.xml &&
         grep -q "8.00 s" /tmp/dump.xml &&
         grep -q "8.00 s" "emulator_dumps/${prefix}_Trim.xml" &&
         grep -q "Intensity" "emulator_dumps/${prefix}_Filter.xml" &&
         grep -q "4.00 s" "emulator_dumps/${prefix}_back.xml" &&
         grep -q 'content-desc="Edited video"' "emulator_dumps/${prefix}_back.xml"; then
        log "QUICK_EDIT_${prefix}=1 Warm + 2x preview, discard restored 8s"
        back
        return
      fi
    fi
  fi
  log "QUICK_EDIT_$prefix=0 return or discard"
  back
}
EDITOR_REACHED=0
walk_phase connected
require_ui "WhatsApp linked"
walk_quick_edit 04_quick
log "EDITOR_REACHED=$EDITOR_REACHED"
walk_phase not-started

# ---- Editor Post HD/Export bar (Advanced Editor -> pick clip -> editor) ----
# The bonus above reaches the Quick Post trim card, not the CapCraft
# editor, so its Post HD/Export bar was uncaptured (Jarvis hold item).
# Best-effort like the bonus: grant media read, open Advanced Editor, tap the
# first picker tile into preview, Add, then wait for both bar labels.
# EDITOR_BAR_CAPTURED=0 is logged plainly if any step misses; the
# screenshot is taken either way so the miss itself is visible.
EDITOR_BAR_CAPTURED=0
if [ "$VIDEO_PUSHED" = "1" ]; then
  adb shell pm grant "$PKG" android.permission.READ_MEDIA_VIDEO >/dev/null 2>&1 || true
  adb shell pm grant "$PKG" android.permission.READ_MEDIA_IMAGES >/dev/null 2>&1 || true
  if tap_text "Advanced Editor"; then
    sleep 4
    shot 06e_editor_picker; dumpwin 06e_editor_picker
    # Tap the first grid tile by its dump bounds (a large clickable
    # node below the Videos/Photos tabs): tap_frac in the physical
    # frame missed the tile entirely (06f stayed on Albums). Tile tap
    # opens preview; preview Add starts the project. If the tap only
    # selected via the ring, Add (1) in the tray does the same.
    grab_dump
    coords=$(python3 - <<'PYEOF'
import re, sys
xml = open('/tmp/dump.xml', encoding='utf-8', errors='ignore').read()
tiles = []
for m in re.finditer(r'<node[^>]*>', xml):
    tag = m.group(0)
    if 'clickable="true"' not in tag:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    if x2 - x1 >= 180 and y2 - y1 >= 180 and y1 >= 300:
        tiles.append((y1, x1, (x1 + x2) // 2, (y1 + y2) // 2))
if tiles:
    tiles.sort()
    print(tiles[0][2], tiles[0][3])
    sys.exit(0)
sys.exit(1)
PYEOF
    )
    if [ -n "$coords" ]; then
      adb shell input tap $coords; log "TAP editor picker first tile bounds centre -> $coords"; sleep 3
    else
      log "MISS editor picker tile node — falling back to tap_frac"
      tap_frac 164 357; sleep 3
    fi
    shot 06e2_editor_preview; dumpwin 06e2_editor_preview
    tap_text "Add" || tap_text "Add (1)" || true
    sleep 3
    # If still on the picker (ring-select path), Add (1) is now live.
    grab_dump
    if grep -q "Albums" /tmp/dump.xml 2>/dev/null; then
      log "EDITOR_BAR: still on picker after Add — retrying Add (1)"
      tap_text "Add (1)" || tap_text "Add" || true
      sleep 3
    fi
    for i in $(seq 1 12); do
      sleep 5; grab_dump
      if grep -q "Post HD" /tmp/dump.xml 2>/dev/null && grep -q "Export" /tmp/dump.xml 2>/dev/null; then break; fi
    done
    shot 06f_editor_post_hd_bar; dumpwin 06f_editor_post_hd_bar
    if grep -q "Post HD" emulator_dumps/06f_editor_post_hd_bar.xml && grep -q "Export" emulator_dumps/06f_editor_post_hd_bar.xml; then
      EDITOR_BAR_CAPTURED=1
    fi
    back; sleep 2
    tap_text "Discard" || true
    sleep 2
  else
    log "EDITOR_BAR: Advanced Editor not tappable from home"
  fi
fi
log "EDITOR_BAR_CAPTURED=$EDITOR_BAR_CAPTURED"
# Return to home for the landscape/settings legs whatever happened.
grab_dump
if ! grep -q "Quick Post" /tmp/dump.xml 2>/dev/null; then
  back; sleep 2; grab_dump
fi
if ! grep -q "Quick Post" /tmp/dump.xml 2>/dev/null; then
  launch_app || log "EDITOR_BAR: relaunch after editor attempt failed"
  wait_for_app || log "EDITOR_BAR: home not re-reached after editor attempt"
fi

# ---- Home in landscape (overflow check) ----
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 3
dismiss_permission
sleep 2
shot 07_picker_landscape
dumpwin 07_picker_landscape
adb shell settings put system user_rotation 0
adb shell settings put system accelerometer_rotation 1
sleep 3

open_settings() {
  # Settings is a bottom tab now (Me renamed, gear glyph); tap its label.
  if tap_text "Settings"; then sleep 3; return 0; fi
  log "MISS Settings tab"; return 1
}

capture_settings() {
  name="$1"
  if open_settings; then
    dumpwin "$name"
    if grep -q "Licences" "emulator_dumps/$name.xml"; then
      log "SETTINGS_CAPTURED=1 $name"; shot "$name"; back; sleep 2
    else
      log "SETTINGS_CAPTURED=0 $name"; mv "emulator_dumps/$name.xml" "emulator_dumps/${name}_miss.xml" 2>/dev/null; shot "${name}_miss"
    fi
  else
    log "SETTINGS_CAPTURED=0 $name"; dumpwin "${name}_miss"; shot "${name}_miss"
  fi
}

# ---- Settings tab (default font) ----
capture_settings 07b_settings

# Linked and recovery Settings were captured before the edit walk.
# Confirm the restored unlinked state still hides logout.
if open_settings; then
  require_ui "Link WhatsApp"
  no_logout
  log "LOGOUT_HIDDEN=1"
  back
fi

# ---- Home at font_scale 1.3 (budget-phone accessibility) ----
# Force-stop first, then change font_scale and let the global config
# change settle before relaunching: launching into the churn on this
# 2 GB emulator can lose the start and leave the launcher in front
# (wait_for_app also relaunches if the app never comes foreground).
adb shell am force-stop "$PKG"
adb shell settings put system font_scale 1.3
sleep 5
if ! launch_app; then
  shot 00_launch_failed_font130
  dumpwin 00_launch_failed_font130
  log "WALK FAILED: could not relaunch $PKG at font_scale 1.3"
  adb shell settings put system font_scale 1.0
  exit 1
fi
sleep 6
if ! wait_for_app; then
  shot 00_app_not_ready_font130
  dumpwin 00_app_not_ready_font130
  log "WALK FAILED: app never became ready at font_scale 1.3"
  adb shell settings put system font_scale 1.0
  exit 1
fi
shot 08_picker_font130
dumpwin 08_picker_font130
# Quick Post visibility at font-scale 1.3: label present on home
# (screenshot judges clipping; this logs presence for the vote).
if grep -q "Quick Post" emulator_dumps/08_picker_font130.xml; then
  log "QUICK_POST_FONT130=1"
else
  log "QUICK_POST_FONT130=0"
fi
# Verify tools and the recent grid at large font scale.
adb shell input swipe 360 850 360 450 300
sleep 2
shot 08a_home_scrolled_font130; dumpwin 08a_home_scrolled_font130
if tap_text "View all"; then
  sleep 2; shot 08c_all_tools_font130; dumpwin 08c_all_tools_font130
  grep -q "Remove background" emulator_dumps/08c_all_tools_font130.xml && log "ALL_TOOLS_FONT130=1" || log "ALL_TOOLS_FONT130=0"
  back; sleep 2
else
  log "ALL_TOOLS_FONT130=0 (View all not tappable at font130)"
fi
adb shell input swipe 360 450 360 900 300
sleep 2
capture_settings 08b_settings_font130
# Font130 Quick Post must open the picker, not the Link dialog: the
# fixture was left not-started after the editor leg, so restore the
# connected phase before tapping Quick Post (also covers Classic).
walk_phase connected
require_ui "WhatsApp linked"
walk_quick_edit 08d_quick_font130
if grep -q "^QUICK_EDIT_04_quick=1 " "$LOG" && grep -q "^QUICK_EDIT_08d_quick_font130=1 " "$LOG"; then
  log "EDIT_APPLIED=1"
else
  log "EDIT_APPLIED=0"
fi
# Add the newest clip only after the portrait walks. The moving time marker
# and asymmetric color bars make letterboxing, crop and rotation distinguishable.
walk_classic_framing() {
  local mode file=/sdcard/DCIM/Camera/quick_landscape.mp4
  ffmpeg -y -v error -f lavfi -i testsrc=duration=6:size=1280x720:rate=30 \
    -c:v libx264 -pix_fmt yuv420p /tmp/quick_landscape.mp4 || return 1
  adb push /tmp/quick_landscape.mp4 "$file" || return 1
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$file" || return 1
  sleep 8
  pick_recent_video 09_landscape || return 1
  for mode in Fit Crop Rotate; do
    tap_text "Classic" || return 1
    tap_text "$mode" || return 1
    shot "09_landscape_${mode}_sheet"
    dumpwin "09_landscape_${mode}_sheet"
    grep -q 'Landscape framing' "emulator_dumps/09_landscape_${mode}_sheet.xml" || return 1
    tap_text "Done" || return 1
    shot "09_landscape_$mode"
    dumpwin "09_landscape_$mode"
    grep -q "text=\"$mode ▾\"" "emulator_dumps/09_landscape_$mode.xml" || return 1
    grep -q 'text="Classic"' "emulator_dumps/09_landscape_$mode.xml" || return 1
  done
  grep -q '90° Clockwise' emulator_dumps/09_landscape_Rotate_sheet.xml || return 1
  tap_text "Classic" || return 1
  tap_text "90° Clockwise" || return 1
  shot 09_landscape_CCW_sheet
  dumpwin 09_landscape_CCW_sheet
  grep -q '90° Counter-Clockwise' emulator_dumps/09_landscape_CCW_sheet.xml || return 1
  tap_text "Done" || return 1
  shot 09_landscape_CCW
  dumpwin 09_landscape_CCW
  grep -q 'Rotate ▾' emulator_dumps/09_landscape_CCW.xml || return 1
  log "CLASSIC_FRAMING=1 Fit Crop Rotate CW and CCW at font130"
}

walk_classic_framing || { log "CLASSIC_FRAMING=0"; exit 1; }
# Private synthetic video and UI-only connection state. Never press a delivery action.
adb shell -T run-as "$PKG" sh -c "'cat > files/delivery-walk.mp4'" < /tmp/claristatus_test.mp4 || exit 1
walk_phase connected
delivery_capture() {
  local mode="$1" prefix="$2"
  adb shell am force-stop "$PKG"
  adb shell am start -W -n "$PKG/com.claristatus.app.MainActivity" --es delivery_walk "$mode" || exit 1
  require_ui "Ready to post"
  sleep 3
  shot "${prefix}_$mode"; dumpwin "${prefix}_$mode"
  grep -q 'Ready to post' "emulator_dumps/${prefix}_$mode.xml" || exit 1
  if [ "$mode" = quick ]; then
    tap_text "Send HD to contact" || exit 1
    require_ui "Review recipient"
    sleep 1
    shot "${prefix}_recipient"; dumpwin "${prefix}_recipient"
  elif [ "$mode" = editor ]; then
    tap_text "Send HD to contact" || exit 1
    require_ui "Example contact"
    tap_text "Example contact" || exit 1
    require_ui "Confirm send HD"
    sleep 1
    shot "${prefix}_confirm"; dumpwin "${prefix}_confirm"
    tap_text "Remove recipient" || exit 1
    require_ui "Choose recipient"
  fi
}
delivery_capture quick 10_font130
delivery_capture editor 10_font130
adb shell am force-stop "$PKG"
adb shell settings put system font_scale 1.0
sleep 3
delivery_capture quick 11_normal
delivery_capture editor 11_normal
delivery_capture parts 11_normal
adb shell am force-stop "$PKG"
adb shell run-as "$PKG" rm -f files/delivery-walk.mp4


# Dark-mode system-bar leg: light tabs keep dark icons
adb shell cmd uimode night yes
adb shell am force-stop "$PKG"
adb shell am start -W -n "$PKG/com.claristatus.app.MainActivity" || exit 1
sleep 5
shot 12_dark_home; dumpwin 12_dark_home
tap_text "Projects" || exit 1
sleep 2
shot 12_dark_projects; dumpwin 12_dark_projects
grep -q "Converted videos" emulator_dumps/12_dark_projects.xml || exit 1
tap_text "Settings" || exit 1
sleep 2
shot 12_dark_settings; dumpwin 12_dark_settings
grep -q "Check for updates" emulator_dumps/12_dark_settings.xml || exit 1
tap_text "Home" || exit 1
sleep 2
shot 12_dark_home_return; dumpwin 12_dark_home_return
grep -q "Quick Post" emulator_dumps/12_dark_home_return.xml || exit 1
adb shell cmd uimode night no
log "DARK_LEG=1"

log "WALK DONE"
ls -la emulator_screenshots/ | tee -a "$LOG"
