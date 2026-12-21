#!/system/bin/sh
# Archived original lhdc_flag_test service script, retained for research.
MODDIR=${0%/*}
LOG="$MODDIR/offload.log"

{
  echo "=== lhdc_flag_test service.sh ==="
  date
  echo "before=$(getprop persist.bluetooth.a2dp_offload.disabled)"
  resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
  rc=$?
  echo "resetprop_exit=$rc"
  echo "after=$(getprop persist.bluetooth.a2dp_offload.disabled)"
  echo "persistent=$(resetprop -P persist.bluetooth.a2dp_offload.disabled)"
} >> "$LOG" 2>&1
