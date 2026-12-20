#!/system/bin/sh
# Convenience helper for running the cover-screen hacks straight from adb shell
# (works even without the daemon):  sh /data/local/tmp/coverhack/coverhack.sh <cmd>
#   recents            open Recents (Task Manager) on the cover screen
#   rotate [0-3]       lock cover rotation (0=normal, 1/3=landscape-ish, 2=upside down)
#   rotate+ / rotate-  step cover rotation
#   reset              back to rotation 0
#   launch PKG/ACT     start an activity on the cover screen (display 1)
#   status             show cover rotation + focus on display 1
DIR=/data/local/tmp/coverhack
case "$1" in
  recents)
    am start -n com.sec.android.app.launcher/com.android.quickstep.RecentsActivity --display 1
    ;;
  rotate)
    [ -n "$2" ] || { echo "usage: $0 rotate 0..3"; exit 1; }
    wm fixed-to-user-rotation -d 1 enabled
    wm user-rotation -d 1 lock "$2"
    ;;
  rotate+)
    CUR=$(wm user-rotation -d 1 | sed -n 's/^lock \([0-3]\)$/\1/p')
    [ -n "$CUR" ] || CUR=0
    wm fixed-to-user-rotation -d 1 enabled
    wm user-rotation -d 1 lock $(( (CUR + 1) % 4 ))
    ;;
  rotate-)
    CUR=$(wm user-rotation -d 1 | sed -n 's/^lock \([0-3]\)$/\1/p')
    [ -n "$CUR" ] || CUR=0
    wm fixed-to-user-rotation -d 1 enabled
    wm user-rotation -d 1 lock $(( (CUR + 3) % 4 ))
    ;;
  reset)
    wm user-rotation -d 1 lock 0
    ;;
  launch)
    [ -n "$2" ] || { echo "usage: $0 launch pkg/activity"; exit 1; }
    am start --display 1 -n "$2"
    ;;
  launcher)
    COMP=$(cat $DIR/launcher.conf 2>/dev/null | tr -d '\r\n')
    if [ -z "$COMP" ]; then
      COMP=$(cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tr -d '\r' | grep -E '^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$' | grep -vE 'FallbackHome|ResolverActivity|^android/' | tail -n 1)
    fi
    [ -n "$COMP" ] || { echo "no cover launcher selected"; exit 1; }
    am start --display 1 -n "$COMP"
    ;;
  nav)
    case "$2" in
      gesture)
        cmd overlay enable-exclusive --user 0 --category com.android.internal.systemui.navbar.gestural
        ;;
      buttons)
        cmd overlay disable --user 0 com.android.internal.systemui.navbar.gestural
        cmd overlay disable --user 0 com.samsung.internal.systemui.navbar.sec_gestural
        cmd overlay disable --user 0 com.samsung.internal.systemui.navbar.sec_gestural_no_hint
        cmd overlay disable --user 0 com.samsung.internal.systemui.navbar.gestural_no_hint
        settings put secure navigation_mode 0
        ;;
      *)
        echo "usage: $0 nav gesture|buttons"; exit 1
        ;;
    esac
    ;;
  taskbar)
    case "$2" in
      off|on)
        VAL=0
        [ "$2" = "on" ] && VAL=1
        settings put global task_bar "$VAL"
        am force-stop com.sec.android.app.launcher
        echo "task_bar=$VAL (launcher restarted)"
        ;;
      *)
        echo "usage: $0 taskbar off|on"; exit 1
        ;;
    esac
    ;;
  keyboard)
    case "$2" in
      off)
        pm disable-user --user 0 com.samsung.android.honeyboard
        echo "Samsung Keyboard (com.samsung.android.honeyboard) disabled for user 0"
        ;;
      on)
        pm enable --user 0 com.samsung.android.honeyboard
        echo "Samsung Keyboard (com.samsung.android.honeyboard) enabled for user 0"
        ;;
      *)
        echo "usage: $0 keyboard off|on"; exit 1
        ;;
    esac
    ;;
  status)
    echo "rotation: $(wm user-rotation -d 1) / fixed: $(wm fixed-to-user-rotation -d 1)"
    dumpsys window | grep -E 'mCurrentFocus' | tail -1
    ;;
  *)
    echo "usage: $0 {recents|rotate 0-3|rotate+|rotate-|reset|launch pkg/act|launcher|nav gesture|nav buttons|taskbar off|taskbar on|keyboard off|keyboard on|status}"
    ;;
esac
