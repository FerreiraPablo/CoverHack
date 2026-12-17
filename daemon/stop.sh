#!/system/bin/sh
# Stop coverhackd; the volume-key grab is released when the process exits.
DIR=/data/local/tmp/coverhack
printf 'stop\n' | nc 127.0.0.1 47111 2>/dev/null
sleep 0.6
PID=$(cat "$DIR/daemon.pid" 2>/dev/null)
if [ -n "$PID" ]; then
  kill "$PID" 2>/dev/null
fi
rm -f "$DIR/daemon.pid"
pkill -f "logcat -b events -v brief -T 1" 2>/dev/null
pkill -f "logcat -v brief -T 1 -s MultiStarApp-Impl:D" 2>/dev/null
echo "coverhackd stopped"
