#!/system/bin/sh
# Send one command to the coverhackd control socket.
# Usage: ctl.sh status | recents | recents on|off | rotate | rotate_ccw | rotate 0..3 | reset | stop | niagara on|off
printf '%s\n' "$*" | nc 127.0.0.1 47111
