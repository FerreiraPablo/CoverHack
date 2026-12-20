/*
 * coverhackd - on-device daemon (runs as uid 2000 "shell") that turns the
 * Galaxy Z Flip 6 cover screen (display 1) into a fully usable main screen.
 *
 * Features:
 *   - Physical keyboard Cmd/Meta+1 : cover rotation 0 (normal)
 *   - Physical keyboard Cmd/Meta+2 : cover rotation 90 deg
 *   - Physical keyboard Cmd/Meta+3 : cover rotation 180 deg
 *   - Physical keyboard Cmd/Meta+4 : cover rotation 270 deg
 *     (keyboards are passively read from /dev/input, not grabbed, and rescanned
 *      every ~1.5 s so Bluetooth/USB keyboards can connect/disconnect anytime)
 *   - Swipe up & hold on cover touchscreen : open Recents on display 1
 *     (completes Android gesture navigation on the cover screen: the native
 *      cover gesture nav provides swipe-up = Home and edge-swipe = Back)
 *   - Cover launcher is selectable (any installed HOME launcher); persisted in
 *     /data/local/tmp/coverhack/launcher.conf, falling back to the current default
 *     HOME launcher when no explicit selection was saved
 *   - Rotation mode is selectable: physical keyboard Cmd/Meta+1..4 (default),
 *     hardware volume keys (long-press Volume Up = +90 deg, long-press Volume
 *     Down = -90 deg), or auto-rotate driven by the app orientation sensor;
 *     persisted in /data/local/tmp/coverhack/rotation_hotkeys.conf
 *
 * Volume keys are only grabbed while the volume rotation-hotkey mode is active.
 *
 * Also listens on 127.0.0.1:47111 for simple line commands:
 *   ping | status | recents | rotate | rotate_ccw | rotate N | reset | stop
 *   | launcher | launcher get | launcher set <pkg/activity>
 *   | auto_home on|off (alias: niagara on|off)
 *   | rotation_hotkeys keyboard|volume|auto
 *   | quick_panel | collapse_panel
 *   | nav gesture | nav buttons
 *
 * A logcat events watcher reacts to the unlocked cover home gaining focus
 * (`input_focus: Focus entering ... SubLauncherWindow`) and replaces it with
 * the selected cover launcher on display 1 (on unlock and after Home gestures).
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/input-event-codes.h>
#include <netinet/in.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#define STATE_DIR "/data/local/tmp/coverhack"
#define LOG_PATH STATE_DIR "/daemon.log"
#define LOCK_PATH STATE_DIR "/daemon.lock"
#define PID_PATH STATE_DIR "/daemon.pid"

#define CTRL_PORT 47111

#define DISPLAY_ID 1

/* touch swipe-up-and-hold -> Recents */
#define TOUCH_BOTTOM_ZONE_PX 52
#define TOUCH_SWIPE_MIN_PX 110
#define TOUCH_MAX_DX_PX 170
#define TOUCH_HOLD_MS 330
#define TOUCH_REFIRE_DELAY_MS 450
#define TOUCH_MAX_SLOTS 10

#define LAUNCHER_CONFIG STATE_DIR "/launcher.conf"
#define HOTKEYS_CONFIG STATE_DIR "/rotation_hotkeys.conf"
#define AUTO_HOME_OFF_MARKER STATE_DIR "/auto_home_off"
#define LEGACY_NIAGARA_OFF_MARKER STATE_DIR "/niagara_off"
#define RECENTS_OFF_MARKER STATE_DIR "/recents_off"
#define FULL_ALLOW_MARKER STATE_DIR "/full_allow_list"
#define POLICY_FILE STATE_DIR "/multistar_policy.txt"
#define EVENT_DEBOUNCE_MS 600
#define OVERLAY_GESTURAL "com.android.internal.systemui.navbar.gestural"
#define OVERLAY_SEC_GESTURAL "com.samsung.internal.systemui.navbar.sec_gestural"
#define OVERLAY_SEC_GESTURAL_NOHINT "com.samsung.internal.systemui.navbar.sec_gestural_no_hint"
#define OVERLAY_GESTURAL_NOHINT "com.samsung.internal.systemui.navbar.gestural_no_hint"

static int g_log_fd = -1;
static volatile sig_atomic_t g_running = 1;

static uint64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000ULL + (uint64_t)(ts.tv_nsec / 1000000L);
}

static void log_msg(const char *fmt, ...) {
    char buf[1024];
    struct timespec ts;
    struct tm tm;
    clock_gettime(CLOCK_REALTIME, &ts);
    localtime_r(&ts.tv_sec, &tm);
    int n = snprintf(buf, sizeof(buf), "%02d:%02d:%02d.%03ld ",
                     tm.tm_hour, tm.tm_min, tm.tm_sec, ts.tv_nsec / 1000000L);
    va_list ap;
    va_start(ap, fmt);
    n += vsnprintf(buf + n, sizeof(buf) - (size_t)n - 1, fmt, ap);
    va_end(ap);
    if (n > (int)sizeof(buf) - 2) n = (int)sizeof(buf) - 2;
    buf[n++] = '\n';
    if (g_log_fd >= 0) {
        ssize_t r = write(g_log_fd, buf, (size_t)n);
        (void)r;
    }
}

/* run a shell command without waiting for it */
static void run_cmd_async(const char *cmd) {
    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        execl("/system/bin/sh", "sh", "-c", cmd, (char *)NULL);
        _exit(127);
    }
}

/* run a shell command and wait for it to finish */
static void run_cmd_sync(const char *cmd) {
    pid_t pid = fork();
    if (pid == 0) {
        execl("/system/bin/sh", "sh", "-c", cmd, (char *)NULL);
        _exit(127);
    } else if (pid > 0) {
        int st;
        while (waitpid(pid, &st, 0) < 0 && errno == EINTR) {}
    }
}

/* ---------------------------------------------------------------- input */

static int open_input_by_name(const char *wanted) {
    for (int i = 0; i < 40; i++) {
        char path[64];
        snprintf(path, sizeof(path), "/dev/input/event%d", i);
        int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;
        char name[80] = {0};
        if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) >= 0 &&
            strcmp(name, wanted) == 0) {
            log_msg("input device '%s' -> %s (fd %d)", wanted, path, fd);
            return fd;
        }
        close(fd);
    }
    log_msg("WARN: input device '%s' not found", wanted);
    return -1;
}

static int lid_closed_from_fd(int fd) {
    unsigned long sw = 0;
    if (fd < 0) return 1; /* assume folded if we cannot read the hinge */
    if (ioctl(fd, EVIOCGSW(sizeof(sw)), &sw) < 0) {
        log_msg("WARN: EVIOCGSW failed: %s", strerror(errno));
        return 1;
    }
    return (sw & (1UL << SW_LID)) ? 1 : 0;
}

/* ------------------------------------------------------------ actions */

static int g_lid_closed = 1;
static int g_rot = 0;
static char g_launcher_component[256];
static int g_launcher_configured = 0;
static int g_hotkey_volume = 0; /* volume-key long-press rotation mode */
static int g_hotkey_auto = 0;   /* auto-rotate mode (driven by the app sensor service) */
/* While opening/switching to Recents, ignore transient "cover home focused" events so the
 * auto-home launcher cannot steal focus from the Recents panel. */
static uint64_t g_recents_guard_until_ms = 0;

static void query_rotation(void) {
    FILE *fp = popen("wm user-rotation -d 1 2>/dev/null", "r");
    if (!fp) return;
    char line[128];
    while (fgets(line, sizeof(line), fp)) {
        int v;
        if (sscanf(line, "lock %d", &v) == 1 && v >= 0 && v <= 3) {
            g_rot = v;
        } else if (strstr(line, "free")) {
            /* leave default 0 if currently free */
        }
    }
    pclose(fp);
    log_msg("current cover rotation: lock %d", g_rot);
}

static void set_rotation(int r) {
    r = ((r % 4) + 4) % 4;
    char cmd[160];
    snprintf(cmd, sizeof(cmd),
             "wm fixed-to-user-rotation -d %d enabled; wm user-rotation -d %d lock %d",
             DISPLAY_ID, DISPLAY_ID, r);
    run_cmd_sync(cmd);
    g_rot = r;
    log_msg("rotation -> %d", r);
}

static void rotate_step(int delta) {
    set_rotation(g_rot + delta);
}

static void do_recents(void) {
    log_msg("action: open recents on display %d", DISPLAY_ID);
    g_recents_guard_until_ms = now_ms() + 1800;
    run_cmd_async("am start -n com.sec.android.app.launcher/com.android.quickstep.RecentsActivity --display 1 >/dev/null 2>&1");
}

static int launcher_component_valid(const char *s) {
    if (!s || !*s || strlen(s) >= sizeof(g_launcher_component) - 1) return 0;
    const char *slash = strchr(s, '/');
    if (!slash || slash == s || slash[1] == '\0') return 0;
    for (const char *p = s; *p; p++) {
        unsigned char c = (unsigned char)*p;
        if (!(isalnum(c) || c == '.' || c == '_' || c == '/' || c == '$' || c == '-')) return 0;
    }
    return 1;
}

static int launcher_component_fallback(const char *s) {
    if (!s || !*s) return 1;
    return strstr(s, "FallbackHome") != NULL || strstr(s, "ResolverActivity") != NULL ||
           strncmp(s, "android/", 8) == 0;
}

/* Discover the user's current default HOME launcher instead of assuming a hardcoded package. */
static int discover_default_launcher(char *out, size_t out_sz) {
    out[0] = 0;
    const char *commands[2] = {
        "cmd package resolve-activity --brief --user 0 "
        "-a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null",
        "cmd package query-activities --brief --user 0 "
        "-a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null"
    };
    for (int i = 0; i < 2 && !out[0]; i++) {
        FILE *fp = popen(commands[i], "r");
        if (!fp) continue;
        char line[256];
        while (fgets(line, sizeof(line), fp)) {
            size_t len = strlen(line);
            while (len > 0 && (line[len - 1] == '\n' || line[len - 1] == '\r' ||
                               line[len - 1] == ' ' || line[len - 1] == '\t')) {
                line[--len] = 0;
            }
            char *start = line;
            while (*start == ' ' || *start == '\t') start++;
            if (!launcher_component_valid(start) || launcher_component_fallback(start)) continue;
            snprintf(out, out_sz, "%s", start);
            if (i == 1) break; /* first installed HOME activity from query-activities */
        }
        pclose(fp);
    }
    return out[0] != 0;
}

static int resolve_launcher_component(void) {
    if (g_launcher_component[0]) return 1;
    if (discover_default_launcher(g_launcher_component, sizeof(g_launcher_component))) {
        log_msg("cover launcher: %s (current default HOME)", g_launcher_component);
        return 1;
    }
    return 0;
}

static void load_launcher_component(void) {
    g_launcher_component[0] = 0;
    g_launcher_configured = 0;
    FILE *fp = fopen(LAUNCHER_CONFIG, "r");
    if (fp) {
        char line[256] = {0};
        if (fgets(line, sizeof(line), fp)) {
            size_t len = strlen(line);
            while (len > 0 && (line[len - 1] == '\n' || line[len - 1] == '\r' || line[len - 1] == ' ' || line[len - 1] == '\t')) {
                line[--len] = 0;
            }
            if (launcher_component_valid(line)) {
                snprintf(g_launcher_component, sizeof(g_launcher_component), "%s", line);
                g_launcher_configured = 1;
            } else {
                log_msg("WARN: invalid launcher config '%s'; ignoring", line);
            }
        }
        fclose(fp);
    }
    if (g_launcher_configured) {
        log_msg("cover launcher: %s", g_launcher_component);
    } else if (resolve_launcher_component()) {
        /* keep following the system default until the user picks one explicitly */
    } else {
        log_msg("cover launcher: none selected (choose an installed HOME launcher in CoverHack)");
    }
}

static void save_launcher_component(void) {
    FILE *fp = fopen(LAUNCHER_CONFIG, "w");
    if (fp) {
        fprintf(fp, "%s\n", g_launcher_component);
        fclose(fp);
    }
}

static int set_launcher_component(const char *component) {
    if (!launcher_component_valid(component)) return 0;
    snprintf(g_launcher_component, sizeof(g_launcher_component), "%s", component);
    g_launcher_configured = 1;
    save_launcher_component();
    log_msg("cover launcher set to %s", g_launcher_component);
    return 1;
}

static int do_launcher(void) {
    if (!resolve_launcher_component()) {
        log_msg("action: open launcher skipped (none selected/available)");
        return 0;
    }
    char cmd[384];
    log_msg("action: open launcher %s on display %d", g_launcher_component, DISPLAY_ID);
    snprintf(cmd, sizeof(cmd), "am start --display 1 -n %s >/dev/null 2>&1", g_launcher_component);
    run_cmd_async(cmd);
    return 1;
}

/* ------------------------------------------- event watcher (auto cover home) */

static int g_events_fd = -1;
static pid_t g_logcat_pid = -1;
static int g_auto_home = 1;
static int g_recents_trigger = 1; /* swipe-up-hold Recents trigger on/off */
static uint64_t g_last_home_trigger_ms = 0;
static char g_event_buf[4096];
static size_t g_event_buf_len = 0;

static void trigger_launcher_home(void) {
    if (!resolve_launcher_component()) {
        log_msg("event: cover home focused -> no cover launcher selected");
        return;
    }
    log_msg("event: cover home focused -> arm launcher %s (waits for unlocked state)",
            g_launcher_component);
    /* The cover home panel can also gain focus on the lock screen (e.g. while swiping
     * up to the bouncer). Only launch the selected launcher once the device is actually
     * unlocked (deviceLocked=0) and the cover home is still focused; retry briefly so
     * an unlock happening within a few seconds of the focus event is caught. */
    char cmd[768];
    snprintf(cmd, sizeof(cmd),
        "sleep 0.25; i=0; while [ $i -lt 8 ]; do "
        "dumpsys window | grep -qE "
        "'mCurrentFocus=Window\\{[^}]*(SubLauncherWindow|SubHomeActivity)' || exit 0; "
        "if dumpsys trust | grep -q 'deviceLocked=0'; then "
        "am start --display 1 -n %s >/dev/null 2>&1; exit 0; fi; "
        "sleep 0.25; i=$((i+1)); done",
        g_launcher_component);
    run_cmd_async(cmd);
}

/* Restore our multistar_cover_widget_policy_list (written by coverhack.ps1 allow-curated /
 * allow-add / allow-remove). MultiStar's plugin overwrites this setting with its 8 hardcoded
 * entries every time its plugin starts (`CoverWidgetDBUtil.d()` in MultiStarImpl.onCreate).
 * Without our entries allow-listed apps - including SystemUI's cover home/CoverBouncer - get the
 * 0.5833x "large cover screen" compat sandbox (tiny UI, broken pattern unlock). */
static void restore_policy_list(void) {
    run_cmd_async(
        "[ -f " POLICY_FILE " ] || exit 0; "
        "want=$(cat " POLICY_FILE "); "
        "cur=$(settings get secure multistar_cover_widget_policy_list); "
        "[ \"$cur\" = \"$want\" ] && exit 0; "
        "settings put secure multistar_cover_widget_policy_list \"$want\"");
}

/* Restore the policy list after MultiStar's plugin clobbered it, then if the cover
 * home/lock screen is focused, re-deliver the home intent so system_server's
 * ActivityStarter re-runs applyCustomizedDensityScaleIfNeeded() on the existing
 * SystemUI task. Without that, a task created during the brief clobbered window keeps
 * its 0.5833x SizeCompatPolicy until SystemUI restarts again. */
static void restore_policy_and_fix_home(void) {
    run_cmd_async(
        "sleep 0.6; "
        "[ -f " POLICY_FILE " ] || exit 0; "
        "want=$(cat " POLICY_FILE "); "
        "cur=$(settings get secure multistar_cover_widget_policy_list); "
        "[ \"$cur\" = \"$want\" ] || settings put secure multistar_cover_widget_policy_list \"$want\"; "
        "if dumpsys window | grep -qE "
        "'mCurrentFocus=Window\\{[^}]*(SubHomeActivity|SubLauncherWindow|CoverBouncer)'; then "
        "am start --display 1 -n com.android.systemui/.subscreen.SubHomeActivity >/dev/null 2>&1; "
        "fi");
}

static void handle_event_line(const char *line) {
    /* Guard: with the full allow list active (>288 packages in multistar_setting_repository),
     * MultiStar's cover widget renders one bitmap per entry and crashes the RemoteViews bitmap
     * limit, destabilising the cover screen. If anything re-enables/starts MultiStar, put it
     * back to disabled-user immediately. */
    if (strstr(line, "am_proc_start") && strstr(line, "com.samsung.android.multistar") &&
        access(FULL_ALLOW_MARKER, F_OK) == 0) {
        log_msg("guard: MultiStar started while full allow list is active -> disabling it");
        run_cmd_async("pm disable-user --user 0 com.samsung.android.multistar >/dev/null 2>&1");
        return;
    }
    /* MultiStar plugin (re)start clobbers multistar_cover_widget_policy_list right after logging
     * "MultiStar onCreate"; put our policy list back a moment later. */
    if (strstr(line, "MultiStar onCreate")) {
        log_msg("guard: MultiStar plugin started (policy list clobbered) -> restoring policy list");
        restore_policy_and_fix_home();
        return;
    }
    /* Samsung One UI Launcher's RecentsActivity hardcodes
     * ActivityOptions.setLaunchDisplayId(0) when launching a tapped card
     * (ShellTransitionManager.getActivityLaunchOptions), so on the cover screen the chosen app
     * is brought to the front on display 0 (the powered-off inner screen) while Recents stays
     * on display 1 - it looks like tapping a card does nothing. When the cover Recents is the
     * focused window, move the launched root task back to display 1 with
     * `am display move-stack <taskId> 1` (the task keeps its state). */
    if (strstr(line, "wm_task_to_front")) {
        const char *p = strchr(line, '[');
        int a = -1, tid = -1, disp = -1;
        if (p && sscanf(p, "[%d,%d,%d]", &a, &tid, &disp) == 3 && disp == 0 && tid > 0) {
            char cmd[512];
            snprintf(cmd, sizeof(cmd),
                     "if dumpsys window | grep -qE "
                     "'mCurrentFocus=Window\\{[^}]*(RecentsActivity)'; then "
                     "am display move-stack %d %d >/dev/null 2>&1; fi",
                     tid, DISPLAY_ID);
            log_msg("recents: task %d launched on display 0 -> move-stack to display %d", tid, DISPLAY_ID);
            run_cmd_async(cmd);
        }
        return;
    }
    if (!g_auto_home || !g_lid_closed) return;
    if (strstr(line, "input_focus") && strstr(line, "Focus entering") &&
        (strstr(line, "SubLauncherWindow") || strstr(line, "SubHomeActivity"))) {
        uint64_t t = now_ms();
        if (t < g_recents_guard_until_ms) return;
        if (t - g_last_home_trigger_ms < EVENT_DEBOUNCE_MS) return;
        g_last_home_trigger_ms = t;
        trigger_launcher_home();
    }
}

static void read_events(void) {
    char tmp[1024];
    for (;;) {
        ssize_t n = read(g_events_fd, tmp, sizeof(tmp));
        if (n <= 0) {
            if (n < 0 && errno == EINTR) continue;
            break;
        }
        for (ssize_t i = 0; i < n; i++) {
            char c = tmp[i];
            if (c == '\n' || c == '\r') {
                if (g_event_buf_len > 0) {
                    g_event_buf[g_event_buf_len] = 0;
                    handle_event_line(g_event_buf);
                    g_event_buf_len = 0;
                }
            } else if (g_event_buf_len < sizeof(g_event_buf) - 1) {
                g_event_buf[g_event_buf_len++] = c;
            }
        }
    }
}

static void start_event_watcher(void) {
    g_auto_home = (access(AUTO_HOME_OFF_MARKER, F_OK) != 0 &&
                   access(LEGACY_NIAGARA_OFF_MARKER, F_OK) != 0) ? 1 : 0;
    g_recents_trigger = (access(RECENTS_OFF_MARKER, F_OK) != 0) ? 1 : 0;
    int p[2];
    if (pipe(p) < 0) {
        log_msg("WARN: pipe() for event watcher failed: %s", strerror(errno));
        return;
    }
    pid_t pid = fork();
    if (pid == 0) {
        dup2(p[1], STDOUT_FILENO);
        dup2(p[1], STDERR_FILENO);
        close(p[0]);
        close(p[1]);
        execl("/system/bin/sh", "sh", "-c",
              "logcat -b events -v brief -T 1 & "
              "logcat -v brief -T 1 -s MultiStarApp-Impl:D & "
              "wait",
              (char *)NULL);
        _exit(127);
    }
    close(p[1]);
    if (pid < 0) {
        close(p[0]);
        log_msg("WARN: fork for event watcher failed: %s", strerror(errno));
        return;
    }
    int fl = fcntl(p[0], F_GETFL, 0);
    if (fl >= 0) fcntl(p[0], F_SETFL, fl | O_NONBLOCK);
    fcntl(p[0], F_SETFD, FD_CLOEXEC);
    g_events_fd = p[0];
    g_logcat_pid = pid;
    log_msg("event watcher started (auto launcher home: %s, launcher: %s)",
            g_auto_home ? "on" : "off", g_launcher_component);
}

static void set_nav_mode(int gesture) {
    char cmd[512];
    if (gesture) {
        snprintf(cmd, sizeof(cmd),
                 "cmd overlay enable-exclusive --user 0 --category %s", OVERLAY_GESTURAL);
    } else {
        snprintf(cmd, sizeof(cmd),
                 "cmd overlay disable --user 0 %s; cmd overlay disable --user 0 %s; "
                 "cmd overlay disable --user 0 %s; cmd overlay disable --user 0 %s; "
                 "settings put secure navigation_mode 0",
                 OVERLAY_GESTURAL, OVERLAY_SEC_GESTURAL,
                 OVERLAY_SEC_GESTURAL_NOHINT, OVERLAY_GESTURAL_NOHINT);
    }
    run_cmd_sync(cmd);
    log_msg("nav mode -> %s", gesture ? "gesture" : "buttons");
}

/* ------------------------------------------------- touch (swipe-up-hold) */

typedef struct {
    int active;
    int x;
    int y;
} touch_slot_t;

static touch_slot_t g_slots[TOUCH_MAX_SLOTS];
static int g_cur_slot = 0;

typedef struct {
    int candidate;      /* single-finger gesture started in bottom gesture zone */
    int moved_up;       /* crossed swipe-up threshold */
    int triggered;      /* Recents already fired during this gesture */
    uint64_t down_ms;
    uint64_t crossed_ms;
    int start_x;
    int start_y;
    int min_y;
    int max_dx;
    int last_count;     /* previous frame's active finger count */
} touch_gesture_t;

static touch_gesture_t g_tg;

/* If the native cover home-gesture animation wins the race on finger-up, bring
 * Recents back ~0.45s later — but only while the cover home screen is on top
 * (never interrupt Recents itself or an app the user switched to). */
static void schedule_recents_refire(void) {
    run_cmd_async(
        "(sleep 0.45; dumpsys window | grep -qE "
        "'mCurrentFocus=Window\\{[^}]*(SubHomeActivity|SubLauncherWindow)' && "
        "am start -n com.sec.android.app.launcher/com.android.quickstep.RecentsActivity "
        "--display 1 >/dev/null 2>&1) >/dev/null 2>&1");
}

/* Panel-native raw touch (0..4095) -> logical display coordinates for current rotation. */
static void raw_to_logical(int rx, int ry, int *lx, int *ly, int *out_w, int *out_h) {
    float px = (float)rx * (748.0f / 4096.0f); /* 0..748 along natural width */
    float py = (float)ry * (720.0f / 4096.0f); /* 0..720 along natural height */
    int x, y, w, h;
    switch (g_rot & 3) {
        case 0:
            x = (int)px; y = (int)py; w = 748; h = 720;
            break;
        case 1:
            x = (int)py; y = (int)(748.0f - px); w = 720; h = 748;
            break;
        case 2:
            x = (int)(748.0f - px); y = (int)(720.0f - py); w = 748; h = 720;
            break;
        default:
            x = (int)(720.0f - py); y = (int)px; w = 720; h = 748;
            break;
    }
    if (x < 0) x = 0;
    if (x >= w) x = w - 1;
    if (y < 0) y = 0;
    if (y >= h) y = h - 1;
    *lx = x;
    *ly = y;
    if (out_w) *out_w = w;
    if (out_h) *out_h = h;
}

static void touch_frame(uint64_t t) {
    int count = 0, ax = 0, ay = 0;
    for (int i = 0; i < TOUCH_MAX_SLOTS; i++) {
        if (g_slots[i].active) {
            count++;
            ax = g_slots[i].x;
            ay = g_slots[i].y;
        }
    }

    if (count == 1) {
        int lx, ly, w, h;
        raw_to_logical(ax, ay, &lx, &ly, &w, &h);
        if (g_tg.last_count == 0) {
            /* finger put down: start candidate if inside the bottom gesture zone */
            g_tg.candidate = (ly >= h - TOUCH_BOTTOM_ZONE_PX);
            g_tg.moved_up = 0;
            g_tg.triggered = 0;
            g_tg.down_ms = t;
            g_tg.crossed_ms = 0;
            g_tg.start_x = lx;
            g_tg.start_y = ly;
            g_tg.min_y = ly;
            g_tg.max_dx = 0;
            if (g_tg.candidate)
                log_msg("touch: candidate down at (%d,%d) screen %dx%d rot %d",
                        lx, ly, w, h, g_rot);
        } else if (g_tg.candidate && !g_tg.triggered) {
            if (ly < g_tg.min_y) g_tg.min_y = ly;
            int dx = lx - g_tg.start_x;
            if (dx < 0) dx = -dx;
            if (dx > g_tg.max_dx) g_tg.max_dx = dx;
            if (!g_tg.moved_up && (g_tg.start_y - ly) >= TOUCH_SWIPE_MIN_PX &&
                g_tg.max_dx <= TOUCH_MAX_DX_PX) {
                g_tg.moved_up = 1;
                g_tg.crossed_ms = t;
                log_msg("touch: swipe-up reached (min_y=%d dx=%d) -> hold %dms",
                        g_tg.min_y, g_tg.max_dx, TOUCH_HOLD_MS);
            }
        }
    } else {
        if (count > 1) {
            if (g_tg.candidate && !g_tg.triggered)
                log_msg("touch: cancelled (multi-touch)");
            g_tg.candidate = 0;
        }
        if (count == 0) {
            if (g_tg.triggered && g_recents_trigger) {
                log_msg("touch: released after hold -> conditional recents refire");
                schedule_recents_refire();
            }
            g_tg.candidate = 0;
            g_tg.moved_up = 0;
            g_tg.triggered = 0;
        }
    }
    g_tg.last_count = count;
}

static void touch_event_cb(const struct input_event *ev, void *ctx) {
    (void)ctx;
    if (ev->type == EV_ABS) {
        switch (ev->code) {
            case ABS_MT_SLOT:
                if (ev->value >= 0 && ev->value < TOUCH_MAX_SLOTS)
                    g_cur_slot = ev->value;
                break;
            case ABS_MT_TRACKING_ID:
                if (g_cur_slot >= 0 && g_cur_slot < TOUCH_MAX_SLOTS)
                    g_slots[g_cur_slot].active = (ev->value >= 0) ? 1 : 0;
                break;
            case ABS_MT_POSITION_X:
                if (g_cur_slot >= 0 && g_cur_slot < TOUCH_MAX_SLOTS)
                    g_slots[g_cur_slot].x = ev->value;
                break;
            case ABS_MT_POSITION_Y:
                if (g_cur_slot >= 0 && g_cur_slot < TOUCH_MAX_SLOTS)
                    g_slots[g_cur_slot].y = ev->value;
                break;
            default:
                break;
        }
    } else if (ev->type == EV_SYN && ev->code == SYN_REPORT) {
        touch_frame(now_ms());
    }
}

/* -------------------------- physical keyboard rotation shortcuts (Cmd+1..4) */

#define KBD_MAX 8

typedef struct {
    int fd;
    char path[32];
} kbd_dev_t;

static kbd_dev_t g_kbd[KBD_MAX];
static int g_kbd_count = 0;
static int g_meta_left = 0;
static int g_meta_right = 0;
static uint64_t g_next_kbd_scan_ms = 0;

static int bit_isset(const unsigned long *bits, int nr) {
    int per = (int)(8 * sizeof(unsigned long));
    return (int)((bits[nr / per] >> (nr % per)) & 1UL);
}

static int kbd_probe(int fd, char *name, size_t namesz) {
    unsigned long evbits[4];
    unsigned long keybits[(KEY_MAX / (8 * sizeof(unsigned long))) + 2];
    memset(evbits, 0, sizeof(evbits));
    memset(keybits, 0, sizeof(keybits));
    if (ioctl(fd, EVIOCGBIT(0, sizeof(evbits)), evbits) < 0) return 0;
    if (!bit_isset(evbits, EV_KEY)) return 0;
    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keybits)), keybits) < 0) return 0;
    if (!bit_isset(keybits, KEY_LEFTMETA) && !bit_isset(keybits, KEY_RIGHTMETA)) return 0;
    if (!bit_isset(keybits, KEY_1) || !bit_isset(keybits, KEY_2) ||
        !bit_isset(keybits, KEY_3) || !bit_isset(keybits, KEY_4)) return 0;
    if (!bit_isset(keybits, KEY_A)) return 0;
    name[0] = 0;
    if (ioctl(fd, EVIOCGNAME(namesz - 1), name) < 0) name[0] = 0;
    return 1;
}

static void kbd_remove(int idx) {
    if (idx < 0 || idx >= g_kbd_count) return;
    log_msg("keyboard disconnected: %s", g_kbd[idx].path);
    close(g_kbd[idx].fd);
    for (int i = idx; i < g_kbd_count - 1; i++) g_kbd[i] = g_kbd[i + 1];
    g_kbd_count--;
    if (g_kbd_count == 0) {
        g_meta_left = 0;
        g_meta_right = 0;
    }
}

static void scan_keyboards(void) {
    for (int i = 0; i < 40 && g_kbd_count < KBD_MAX; i++) {
        char path[32];
        snprintf(path, sizeof(path), "/dev/input/event%d", i);
        int already = 0;
        for (int j = 0; j < g_kbd_count; j++) {
            if (strcmp(g_kbd[j].path, path) == 0) { already = 1; break; }
        }
        if (already) continue;
        int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;
        char name[80] = {0};
        if (!kbd_probe(fd, name, sizeof(name))) { close(fd); continue; }
        g_kbd[g_kbd_count].fd = fd;
        snprintf(g_kbd[g_kbd_count].path, sizeof(g_kbd[g_kbd_count].path), "%s", path);
        g_kbd_count++;
        log_msg("keyboard: '%s' -> %s (fd %d) [Cmd+1..4 = rotation 0/90/180/270]",
                name, path, fd);
    }
}

static void kbd_handle_event(const struct input_event *ev) {
    if (g_hotkey_volume || g_hotkey_auto) return; /* keyboard shortcuts disabled outside keyboard mode */
    if (ev->type != EV_KEY) return;
    int code = ev->code;
    int val = ev->value;
    if (code == KEY_LEFTMETA) { g_meta_left = (val != 0); return; }
    if (code == KEY_RIGHTMETA) { g_meta_right = (val != 0); return; }
    if (val != 1) return;                       /* only on key press, ignore repeat */
    if (!g_meta_left && !g_meta_right) return;  /* Cmd/Meta must be held */
    if (code < KEY_1 || code > KEY_4) return;
    int target = code - KEY_1;                  /* 1->0, 2->90, 3->180, 4->270 */
    log_msg("keyboard: Cmd+%d -> rotation %d (%d deg)", target + 1, target, target * 90);
    set_rotation(target);
}

static int kbd_drain(int idx) {
    struct input_event evs[64];
    for (;;) {
        ssize_t n = read(g_kbd[idx].fd, evs, sizeof(evs));
        if (n < 0) {
            if (errno == EINTR) continue;
            if (errno == EAGAIN || errno == EWOULDBLOCK) return 0;
            return -1;
        }
        if (n == 0) return -1;
        size_t count = (size_t)n / sizeof(struct input_event);
        for (size_t i = 0; i < count; i++) kbd_handle_event(&evs[i]);
    }
}

static int ms_until_kbd_scan(uint64_t t) {
    if (g_next_kbd_scan_ms == 0 || g_next_kbd_scan_ms <= t) return 0;
    uint64_t d = g_next_kbd_scan_ms - t;
    return d > 1000 ? 1000 : (int)d;
}

/* ------------------------- hardware volume keys as rotation hotkeys */

#define VOL_MAX 4
#define VOLUME_LONG_PRESS_MS 600

typedef struct {
    int fd;
    char path[32];
} vol_dev_t;

static vol_dev_t g_vol[VOL_MAX];
static int g_vol_count = 0;
static int g_vol_grabbed = 0;
static int g_vol_key_down = 0;      /* KEY_VOLUMEUP / KEY_VOLUMEDOWN while held */
static int g_vol_key_triggered = 0; /* already rotated for this press */
static uint64_t g_vol_key_down_ms = 0;

static int volume_probe(int fd) {
    unsigned long evbits[4];
    unsigned long keybits[(KEY_MAX / (8 * sizeof(unsigned long))) + 2];
    memset(evbits, 0, sizeof(evbits));
    memset(keybits, 0, sizeof(keybits));
    if (ioctl(fd, EVIOCGBIT(0, sizeof(evbits)), evbits) < 0) return 0;
    if (!bit_isset(evbits, EV_KEY)) return 0;
    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keybits)), keybits) < 0) return 0;
    int up = bit_isset(keybits, KEY_VOLUMEUP);
    int down = bit_isset(keybits, KEY_VOLUMEDOWN);
    if (!up && !down) return 0;
    /* Only built-in volume-key devices (pmic_resin_flex / gpio_keys_flex). Skip
     * composite devices/keyboards so grabbing never breaks typing or keyboard keys. */
    if (bit_isset(keybits, KEY_A) || bit_isset(keybits, KEY_LEFTMETA) ||
        bit_isset(keybits, KEY_RIGHTMETA) || bit_isset(keybits, KEY_ENTER)) return 0;
    return 1;
}

static void scan_volume_keys(void) {
    for (int i = 0; i < 40 && g_vol_count < VOL_MAX; i++) {
        char path[32];
        snprintf(path, sizeof(path), "/dev/input/event%d", i);
        int already = 0;
        for (int j = 0; j < g_vol_count; j++) {
            if (strcmp(g_vol[j].path, path) == 0) { already = 1; break; }
        }
        if (already) continue;
        int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;
        if (!volume_probe(fd)) { close(fd); continue; }
        g_vol[g_vol_count].fd = fd;
        snprintf(g_vol[g_vol_count].path, sizeof(g_vol[g_vol_count].path), "%s", path);
        g_vol_count++;
        log_msg("volume keys: %s (fd %d)", path, fd);
    }
    if (g_vol_count == 0) log_msg("WARN: no built-in volume-key input devices found");
}

static void set_volume_grab(int grab) {
    grab = grab ? 1 : 0;
    if (grab == g_vol_grabbed) return;
    for (int i = 0; i < g_vol_count; i++) {
        if (ioctl(g_vol[i].fd, EVIOCGRAB, (void *)(long)grab) < 0) {
            log_msg("WARN: EVIOCGRAB(%s, %d) failed: %s", g_vol[i].path, grab, strerror(errno));
        }
    }
    g_vol_grabbed = grab;
}

static const char *hotkey_mode_name(void) {
    if (g_hotkey_auto) return "auto";
    if (g_hotkey_volume) return "volume";
    return "keyboard";
}

static void save_hotkey_mode(void) {
    FILE *fp = fopen(HOTKEYS_CONFIG, "w");
    if (fp) {
        fprintf(fp, "%s\n", hotkey_mode_name());
        fclose(fp);
    }
}

static void set_hotkey_mode(const char *mode) {
    g_hotkey_volume = 0;
    g_hotkey_auto = 0;
    if (strcmp(mode, "volume") == 0) {
        g_hotkey_volume = 1;
    } else if (strcmp(mode, "auto") == 0) {
        g_hotkey_auto = 1;
    }
    g_vol_key_down = 0;
    g_vol_key_triggered = 0;
    g_vol_key_down_ms = 0;
    set_volume_grab(g_hotkey_volume);
    save_hotkey_mode();
    if (g_hotkey_volume) {
        log_msg("rotation mode -> volume keys (hold Volume Up +90, hold Volume Down -90, 600ms)");
    } else if (g_hotkey_auto) {
        log_msg("rotation mode -> auto (app orientation sensor)");
    } else {
        log_msg("rotation mode -> keyboard Cmd+1..4");
    }
}

static void load_hotkey_mode(void) {
    g_hotkey_volume = 0;
    g_hotkey_auto = 0;
    FILE *fp = fopen(HOTKEYS_CONFIG, "r");
    if (fp) {
        char line[64] = {0};
        if (fgets(line, sizeof(line), fp)) {
            size_t len = strlen(line);
            while (len > 0 && (line[len - 1] == '\n' || line[len - 1] == '\r' ||
                               line[len - 1] == ' ' || line[len - 1] == '\t')) {
                line[--len] = 0;
            }
            if (strcmp(line, "volume") == 0) {
                g_hotkey_volume = 1;
            } else if (strcmp(line, "auto") == 0) {
                g_hotkey_auto = 1;
            } else if (strcmp(line, "keyboard") != 0) {
                log_msg("WARN: invalid rotation mode config '%s'; using keyboard", line);
            }
        }
        fclose(fp);
    }
    log_msg("rotation mode: %s", hotkey_mode_name());
}

static void vol_handle_event(const struct input_event *ev) {
    if (!g_hotkey_volume) return;
    if (ev->type != EV_KEY) return;
    int code = ev->code;
    if (code != KEY_VOLUMEUP && code != KEY_VOLUMEDOWN) return;
    if (ev->value == 1) {
        if (g_vol_key_down != 0) return;
        g_vol_key_down = code;
        g_vol_key_triggered = 0;
        g_vol_key_down_ms = now_ms();
        log_msg("volume: %s down (hold %dms to rotate)",
                code == KEY_VOLUMEUP ? "UP" : "DOWN", VOLUME_LONG_PRESS_MS);
    } else if (ev->value == 0) {
        if (g_vol_key_down == code) {
            if (!g_vol_key_triggered) {
                log_msg("volume: %s released before long press -> ignored",
                        code == KEY_VOLUMEUP ? "UP" : "DOWN");
            }
            g_vol_key_down = 0;
            g_vol_key_triggered = 0;
        }
    }
    /* value == 2 is a kernel auto-repeat; ignore until long-press threshold is met. */
}

static void check_volume_long_press(uint64_t t) {
    if (!g_hotkey_volume || g_vol_key_down == 0 || g_vol_key_triggered) return;
    if (t - g_vol_key_down_ms < VOLUME_LONG_PRESS_MS) return;
    g_vol_key_triggered = 1;
    if (g_vol_key_down == KEY_VOLUMEUP) {
        log_msg("volume: UP long press -> rotation +90");
        rotate_step(+1);
    } else if (g_vol_key_down == KEY_VOLUMEDOWN) {
        log_msg("volume: DOWN long press -> rotation -90");
        rotate_step(-1);
    }
}

static int ms_until_volume_long_press(uint64_t t) {
    if (!g_hotkey_volume || g_vol_key_down == 0 || g_vol_key_triggered) return 1000;
    uint64_t deadline = g_vol_key_down_ms + VOLUME_LONG_PRESS_MS;
    if (deadline <= t) return 0;
    uint64_t diff = deadline - t;
    return diff > 1000 ? 1000 : (int)diff;
}

static void vol_drain(int idx) {
    struct input_event evs[32];
    for (;;) {
        ssize_t n = read(g_vol[idx].fd, evs, sizeof(evs));
        if (n < 0) {
            if (errno == EINTR) continue;
            if (errno == EAGAIN || errno == EWOULDBLOCK) return;
            return;
        }
        if (n == 0) return;
        size_t count = (size_t)n / sizeof(struct input_event);
        for (size_t i = 0; i < count; i++) vol_handle_event(&evs[i]);
        if (n < (ssize_t)sizeof(evs)) return;
    }
}

/* ------------------------------------------------------- touch recents timer */

static void check_timers(uint64_t t) {
    if (g_tg.candidate && g_tg.moved_up && !g_tg.triggered && g_tg.last_count == 1 &&
        (t - g_tg.crossed_ms) >= TOUCH_HOLD_MS) {
        g_tg.triggered = 1;
        if (g_recents_trigger) {
            log_msg("touch: swipe-up-hold -> recents");
            do_recents();
        } else {
            log_msg("touch: swipe-up-hold ignored (recents trigger disabled)");
        }
    }
}

static int ms_until_next_timer(uint64_t t) {
    uint64_t next = 0;
    if (g_tg.candidate && g_tg.moved_up && !g_tg.triggered && g_tg.last_count == 1) {
        uint64_t d = g_tg.crossed_ms + TOUCH_HOLD_MS;
        if (next == 0 || d < next) next = d;
    }
    if (next == 0) return 1000;
    if (next <= t) return 0;
    uint64_t diff = next - t;
    return diff > 1000 ? 1000 : (int)diff;
}

/* drain events from an fd, calling handler for EV_KEY / EV_SW */
typedef void (*event_cb_t)(const struct input_event *ev, void *ctx);

static void drain_fd(int fd, event_cb_t cb, void *ctx) {
    struct input_event evs[64];
    for (;;) {
        ssize_t n = read(fd, evs, sizeof(evs));
        if (n <= 0) {
            if (n < 0 && errno == EINTR) continue;
            break;
        }
        size_t count = (size_t)n / sizeof(struct input_event);
        for (size_t i = 0; i < count; i++) cb(&evs[i], ctx);
        if (n < (ssize_t)sizeof(evs)) break;
    }
}

static void flip_event_cb(const struct input_event *ev, void *ctx) {
    (void)ctx;
    if (ev->type != EV_SW || ev->code != SW_LID) return;
    int closed = ev->value ? 1 : 0;
    if (closed == g_lid_closed) return;
    g_lid_closed = closed;
    log_msg("lid %s", closed ? "CLOSED (cover mode)" : "OPEN (main mode)");
}

/* ----------------------------------------------------------- control socket */

static int g_listen_fd = -1;

static void handle_client(int cfd) {
    char buf[256] = {0};
    ssize_t n = read(cfd, buf, sizeof(buf) - 1);
    if (n <= 0) return;
    while (n > 0 && (buf[n - 1] == '\n' || buf[n - 1] == '\r' || buf[n - 1] == ' ')) buf[--n] = 0;
    char reply[256];

    if (strcmp(buf, "ping") == 0) {
        snprintf(reply, sizeof(reply), "pong\n");
    } else if (strcmp(buf, "status") == 0) {
        snprintf(reply, sizeof(reply),
                 "ok lid_closed=%d rotation=%d auto_home=%d launcher=%s rotation_hotkeys=%s "
                 "recents_trigger=%d kbd=%d\n",
                 g_lid_closed, g_rot, g_auto_home, g_launcher_component,
                 hotkey_mode_name(), g_recents_trigger, g_kbd_count);
    } else if (strcmp(buf, "auto_home on") == 0 || strcmp(buf, "auto_home off") == 0 ||
               strcmp(buf, "niagara on") == 0 || strcmp(buf, "niagara off") == 0) {
        int on = (strstr(buf, " on") != NULL);
        if (on) {
            unlink(AUTO_HOME_OFF_MARKER);
            unlink(LEGACY_NIAGARA_OFF_MARKER);
            g_auto_home = 1;
        } else {
            int mfd = open(AUTO_HOME_OFF_MARKER, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
            if (mfd >= 0) close(mfd);
            g_auto_home = 0;
        }
        log_msg("auto launcher home -> %s", on ? "on" : "off");
        snprintf(reply, sizeof(reply), "ok auto_home=%s\n", on ? "on" : "off");
    } else if (strcmp(buf, "recents on") == 0 || strcmp(buf, "recents off") == 0) {
        int on = (strcmp(buf, "recents on") == 0);
        if (on) {
            unlink(RECENTS_OFF_MARKER);
            g_recents_trigger = 1;
        } else {
            int mfd = open(RECENTS_OFF_MARKER, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
            if (mfd >= 0) close(mfd);
            g_recents_trigger = 0;
        }
        log_msg("recents trigger -> %s", on ? "on" : "off");
        snprintf(reply, sizeof(reply), "ok recents_trigger=%s\n", on ? "on" : "off");
    } else if (strcmp(buf, "recents") == 0) {
        do_recents();
        snprintf(reply, sizeof(reply), "ok recents\n");
    } else if (strcmp(buf, "rotate") == 0 || strcmp(buf, "rotate_cw") == 0) {
        rotate_step(+1);
        snprintf(reply, sizeof(reply), "ok rotation=%d\n", g_rot);
    } else if (strcmp(buf, "rotate_ccw") == 0) {
        rotate_step(-1);
        snprintf(reply, sizeof(reply), "ok rotation=%d\n", g_rot);
    } else if (strncmp(buf, "rotate ", 7) == 0) {
        int v = atoi(buf + 7);
        set_rotation(v);
        snprintf(reply, sizeof(reply), "ok rotation=%d\n", g_rot);
    } else if (strcmp(buf, "reset") == 0) {
        set_rotation(0);
        snprintf(reply, sizeof(reply), "ok rotation=0\n");
    } else if (strcmp(buf, "launcher") == 0) {
        if (do_launcher()) {
            snprintf(reply, sizeof(reply), "ok launcher=%s\n", g_launcher_component);
        } else {
            snprintf(reply, sizeof(reply), "err no_launcher\n");
        }
    } else if (strcmp(buf, "launcher get") == 0) {
        if (resolve_launcher_component()) {
            snprintf(reply, sizeof(reply), "ok launcher=%s\n", g_launcher_component);
        } else {
            snprintf(reply, sizeof(reply), "err no_launcher\n");
        }
    } else if (strncmp(buf, "launcher set ", 13) == 0) {
        if (set_launcher_component(buf + 13)) {
            snprintf(reply, sizeof(reply), "ok launcher=%s\n", g_launcher_component);
        } else {
            snprintf(reply, sizeof(reply), "err invalid launcher\n");
        }
    } else if (strncmp(buf, "rotation_hotkeys ", 17) == 0 || strncmp(buf, "hotkeys ", 8) == 0) {
        const char *mode = (strncmp(buf, "rotation_hotkeys ", 17) == 0) ? (buf + 17) : (buf + 8);
        if (strcmp(mode, "keyboard") == 0 || strcmp(mode, "volume") == 0 ||
            strcmp(mode, "auto") == 0) {
            set_hotkey_mode(mode);
            snprintf(reply, sizeof(reply), "ok rotation_hotkeys=%s\n", hotkey_mode_name());
        } else {
            snprintf(reply, sizeof(reply), "err invalid rotation_hotkeys\n");
        }
    } else if (strcmp(buf, "quick_panel") == 0) {
        log_msg("action: open native cover quick panel");
        run_cmd_async("cmd statusbar expand-settings >/dev/null 2>&1");
        snprintf(reply, sizeof(reply), "ok quick_panel\n");
    } else if (strcmp(buf, "collapse_panel") == 0) {
        log_msg("action: collapse native cover quick panel");
        run_cmd_async("cmd statusbar collapse >/dev/null 2>&1");
        snprintf(reply, sizeof(reply), "ok collapse_panel\n");
    } else if (strcmp(buf, "nav gesture") == 0 || strcmp(buf, "gesture") == 0) {
        set_nav_mode(1);
        snprintf(reply, sizeof(reply), "ok nav=gesture\n");
    } else if (strcmp(buf, "nav buttons") == 0 || strcmp(buf, "buttons") == 0) {
        set_nav_mode(0);
        snprintf(reply, sizeof(reply), "ok nav=buttons\n");
    } else if (strcmp(buf, "stop") == 0 || strcmp(buf, "quit") == 0) {
        snprintf(reply, sizeof(reply), "ok stopping\n");
        g_running = 0;
    } else {
        snprintf(reply, sizeof(reply), "err unknown\n");
    }
    ssize_t w = write(cfd, reply, strlen(reply));
    (void)w;
    log_msg("ctl: '%s'", buf);
}

static void setup_socket(void) {
    g_listen_fd = socket(AF_INET, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (g_listen_fd < 0) {
        log_msg("WARN: socket() failed: %s", strerror(errno));
        return;
    }
    int one = 1;
    setsockopt(g_listen_fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons(CTRL_PORT);
    if (bind(g_listen_fd, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
        log_msg("WARN: bind(%d) failed: %s", CTRL_PORT, strerror(errno));
        close(g_listen_fd);
        g_listen_fd = -1;
        return;
    }
    if (listen(g_listen_fd, 4) < 0) {
        log_msg("WARN: listen failed: %s", strerror(errno));
        close(g_listen_fd);
        g_listen_fd = -1;
        return;
    }
    log_msg("control socket listening on 127.0.0.1:%d", CTRL_PORT);
}

/* ------------------------------------------------------------------ main */

static void on_term(int sig) {
    (void)sig;
    g_running = 0;
}

int main(int argc, char **argv) {
    int daemonize = 0;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--daemon") == 0) daemonize = 1;
        else if (strcmp(argv[i], "--foreground") == 0) daemonize = 0;
    }

    mkdir(STATE_DIR, 0755);

    if (daemonize) {
        pid_t p = fork();
        if (p < 0) return 1;
        if (p > 0) _exit(0);
        setsid();
        p = fork();
        if (p < 0) _exit(1);
        if (p > 0) _exit(0);
        int dn = open("/dev/null", O_RDWR);
        if (dn >= 0) {
            dup2(dn, 0);
            dup2(dn, 1);
            dup2(dn, 2);
            if (dn > 2) close(dn);
        }
    }

    {
        struct stat st;
        if (stat(LOG_PATH, &st) == 0 && st.st_size > 256 * 1024) {
            rename(LOG_PATH, LOG_PATH ".old");
        }
    }
    g_log_fd = open(LOG_PATH, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
    if (g_log_fd < 0) {
        /* fall back to stderr (which is /dev/null when daemonized) */
        g_log_fd = 2;
    }

    /* single instance */
    int lock_fd = open(LOCK_PATH, O_RDWR | O_CREAT | O_CLOEXEC, 0644);
    if (lock_fd >= 0) {
        if (flock(lock_fd, LOCK_EX | LOCK_NB) < 0) {
            log_msg("another coverhackd is already running; exiting");
            return 0;
        }
    }
    {
        char pidbuf[32];
        int n = snprintf(pidbuf, sizeof(pidbuf), "%d\n", (int)getpid());
        int pfd = open(PID_PATH, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
        if (pfd >= 0) {
            ssize_t w = write(pfd, pidbuf, (size_t)n);
            (void)w;
            close(pfd);
        }
    }

    signal(SIGPIPE, SIG_IGN);
    signal(SIGCHLD, SIG_IGN);
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_term;
    sigaction(SIGTERM, &sa, NULL);
    sigaction(SIGINT, &sa, NULL);

    log_msg("==== coverhackd starting (pid %d) ====", (int)getpid());

    load_launcher_component();
    load_hotkey_mode();

    int flip_fd = open_input_by_name("flip");
    int touch_fd = open_input_by_name("sec_touchscreen2");

    memset(g_slots, 0, sizeof(g_slots));
    memset(&g_tg, 0, sizeof(g_tg));
    if (touch_fd < 0) log_msg("WARN: cover touchscreen not found; swipe-up-hold disabled");

    /* make sure display 1 can be rotated by user rotation and read current value */
    run_cmd_sync("wm fixed-to-user-rotation -d 1 enabled");
    query_rotation();

    g_lid_closed = lid_closed_from_fd(flip_fd);
    log_msg("initial lid state: %s", g_lid_closed ? "CLOSED" : "OPEN");

    scan_keyboards();
    g_next_kbd_scan_ms = now_ms() + 1500;
    if (g_kbd_count == 0) log_msg("no physical keyboard found yet (will rescan)");
    scan_volume_keys();
    set_volume_grab(g_hotkey_volume);

    setup_socket();
    restore_policy_list();
    start_event_watcher();

    while (g_running) {
        struct pollfd pfds[8 + KBD_MAX + VOL_MAX];
        int nfds = 0;
        int idx_flip = -1, idx_touch = -1, idx_listen = -1, idx_events = -1;
        int idx_kbd[KBD_MAX];
        int idx_vol[VOL_MAX];
        for (int i = 0; i < KBD_MAX; i++) idx_kbd[i] = -1;
        for (int i = 0; i < VOL_MAX; i++) idx_vol[i] = -1;
        if (flip_fd >= 0) { idx_flip = nfds; pfds[nfds].fd = flip_fd; pfds[nfds].events = POLLIN; nfds++; }
        if (touch_fd >= 0) { idx_touch = nfds; pfds[nfds].fd = touch_fd; pfds[nfds].events = POLLIN; nfds++; }
        if (g_listen_fd >= 0) { idx_listen = nfds; pfds[nfds].fd = g_listen_fd; pfds[nfds].events = POLLIN; nfds++; }
        if (g_events_fd >= 0) { idx_events = nfds; pfds[nfds].fd = g_events_fd; pfds[nfds].events = POLLIN; nfds++; }
        for (int i = 0; i < g_kbd_count; i++) {
            idx_kbd[i] = nfds;
            pfds[nfds].fd = g_kbd[i].fd;
            pfds[nfds].events = POLLIN;
            nfds++;
        }
        for (int i = 0; i < g_vol_count; i++) {
            idx_vol[i] = nfds;
            pfds[nfds].fd = g_vol[i].fd;
            pfds[nfds].events = POLLIN;
            nfds++;
        }

        uint64_t t = now_ms();
        int tmo_timer = ms_until_next_timer(t);
        int tmo_scan = ms_until_kbd_scan(t);
        int tmo_vol = ms_until_volume_long_press(t);
        int timeout = tmo_timer < tmo_scan ? tmo_timer : tmo_scan;
        if (tmo_vol < timeout) timeout = tmo_vol;
        int pr = poll(pfds, (nfds_t)nfds, timeout);
        if (pr < 0) {
            if (errno == EINTR) continue;
            log_msg("poll error: %s", strerror(errno));
            break;
        }
        if (idx_flip >= 0 && (pfds[idx_flip].revents & POLLIN)) drain_fd(flip_fd, flip_event_cb, NULL);
        if (idx_touch >= 0 && (pfds[idx_touch].revents & POLLIN)) drain_fd(touch_fd, touch_event_cb, NULL);
        int kbd_n = g_kbd_count;
        for (int i = kbd_n - 1; i >= 0; i--) {
            if (idx_kbd[i] < 0) continue;
            short re = pfds[idx_kbd[i]].revents;
            if (re & POLLIN) {
                if (kbd_drain(i) < 0) kbd_remove(i);
            } else if (re & (POLLERR | POLLHUP | POLLNVAL)) {
                kbd_remove(i);
            }
        }
        for (int i = 0; i < g_vol_count; i++) {
            if (idx_vol[i] < 0) continue;
            if (pfds[idx_vol[i]].revents & POLLIN) vol_drain(i);
        }
        if (idx_listen >= 0 && (pfds[idx_listen].revents & POLLIN)) {
            for (;;) {
                int cfd = accept(g_listen_fd, NULL, NULL);
                if (cfd < 0) break;
                struct timeval tv = {1, 0};
                setsockopt(cfd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
                handle_client(cfd);
                close(cfd);
            }
        }
        if (idx_events >= 0 && (pfds[idx_events].revents & (POLLIN | POLLHUP))) {
            read_events();
            if (pfds[idx_events].revents & POLLHUP) {
                log_msg("WARN: event watcher pipe closed");
                close(g_events_fd);
                g_events_fd = -1;
            }
        }
        uint64_t now = now_ms();
        if (g_next_kbd_scan_ms == 0 || now >= g_next_kbd_scan_ms) {
            scan_keyboards();
            g_next_kbd_scan_ms = now + 1500;
        }
        uint64_t loop_now = now_ms();
        check_timers(loop_now);
        check_volume_long_press(loop_now);
    }

    log_msg("coverhackd stopping");
    if (g_logcat_pid > 0) kill(g_logcat_pid, SIGTERM);
    if (g_events_fd >= 0) close(g_events_fd);
    set_volume_grab(0);
    for (int i = 0; i < g_vol_count; i++) close(g_vol[i].fd);
    for (int i = 0; i < g_kbd_count; i++) close(g_kbd[i].fd);
    if (flip_fd >= 0) close(flip_fd);
    if (touch_fd >= 0) close(touch_fd);
    if (g_listen_fd >= 0) close(g_listen_fd);
    if (lock_fd >= 0) close(lock_fd);
    return 0;
}
