#!/system/bin/sh
# Optional diagnostic carried forward from the earlier lhdc_flag_test module.
# Disabled by default: set offload_flag_test.conf to exactly "1" to opt in.
MODDIR="${0%/*}"
LOG="$MODDIR/offload_flag_test.log"
CONFIG="$MODDIR/offload_flag_test.conf"

MODE="0"
[ -f "$CONFIG" ] && MODE="$(tr -d '[:space:]' < "$CONFIG" 2>/dev/null)"

{
  echo "=== Unified LHDC: optional A2DP offload property experiment ==="
  date
  echo "mode=$MODE"
  echo "before=$(getprop persist.bluetooth.a2dp_offload.disabled)"
  if [ "$MODE" = "1" ]; then
    resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
    echo "resetprop_exit=$?"
  else
    echo "skipped=offload_flag_test.conf is not 1"
  fi
  echo "after=$(getprop persist.bluetooth.a2dp_offload.disabled)"
  echo "persistent=$(resetprop -P persist.bluetooth.a2dp_offload.disabled 2>/dev/null)"
} >> "$LOG" 2>&1
