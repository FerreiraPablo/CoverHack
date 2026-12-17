#!/system/bin/sh
# Start (or restart) coverhackd on the device. Run as the shell user via adb.
DIR=/data/local/tmp/coverhack
PIDF=$DIR/daemon.pid

if [ -f "$PIDF" ]; then
  PID=$(cat "$PIDF" 2>/dev/null)
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null
    i=0
    while kill -0 "$PID" 2>/dev/null && [ $i -lt 20 ]; do
      sleep 0.1
      i=$((i + 1))
    done
    kill -9 "$PID" 2>/dev/null
  fi
fi
rm -f "$PIDF"
# clean up logcat watchers left over from a previous daemon instance
pkill -f "logcat -b events -v brief -T 1" 2>/dev/null
pkill -f "logcat -v brief -T 1 -s MultiStarApp-Impl:D" 2>/dev/null

$DIR/coverhackd --daemon
sleep 1

echo "--- daemon log (tail) ---"
tail -n 14 "$DIR/daemon.log" 2>/dev/null
echo "--- status ---"
printf 'status\n' | nc 127.0.0.1 47111 2>/dev/null || echo "(control socket not responding)"
