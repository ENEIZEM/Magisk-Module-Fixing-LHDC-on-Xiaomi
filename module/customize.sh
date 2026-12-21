#!/system/bin/sh

# Unified LHDC module installer. The module is intentionally device/build locked.

lang="$(getprop persist.sys.locale | cut -d '-' -f 1)"
[ -n "$lang" ] || lang="$(getprop ro.product.locale | cut -d '-' -f 1)"
msg() {
  case "$lang" in
    ru) printf '%s\n' "$1" ;;
    *)  printf '%s\n' "$2" ;;
  esac
}
fail() {
  msg "ОШИБКА: $1" "ERROR: $2"
  abort
}

msg "Единый модуль LHDC V5 для Xiaomi — установка" "Unified LHDC V5 module for Xiaomi — installer"
msg " " " "

DEVICE="$(getprop ro.product.device)"
MODEL="$(getprop ro.product.model)"
SDK="$(getprop ro.build.version.sdk)"
BUILD="$(getprop ro.build.version.incremental)"

[ "$DEVICE" = "sweet" ] || fail "Модуль предназначен для sweet (обнаружено: $DEVICE)" "This module targets sweet (found: $DEVICE)"
[ "$MODEL" = "2209116AG" ] || fail "Ожидалась модель 2209116AG (обнаружено: $MODEL)" "Expected model 2209116AG (found: $MODEL)"
[ "$SDK" = "33" ] || fail "Ожидался Android 13 / SDK 33 (обнаружено: $SDK)" "Expected Android 13 / SDK 33 (found: $SDK)"
[ "$BUILD" = "V816.0.34.0.THGMIXM" ] || fail "Непроверенная сборка: $BUILD" "Unvalidated firmware build: $BUILD"

LIB32="$MODPATH/system/system_ext/lib/libbluetooth_qti.so"
LIB64="$MODPATH/system/system_ext/lib64/libbluetooth_qti.so"
[ -s "$LIB32" ] || fail "Отсутствует ARM32 libbluetooth_qti.so в архиве" "ARM32 libbluetooth_qti.so is missing from the package"
[ -s "$LIB64" ] || fail "Отсутствует ARM64 libbluetooth_qti.so в архиве" "ARM64 libbluetooth_qti.so is missing from the package"

SRC="/vendor/etc/audio/audio_policy_configuration.xml"
QTI="/vendor/etc/bluetooth_qti_audio_policy_configuration.xml"
DEST="$MODPATH/system/vendor/etc/audio/audio_policy_configuration.xml"
BACKUP="$MODPATH/original_audio_policy_configuration.xml"
OLD_BACKUP="/data/adb/modules/lhdc_qti_policy_sweet/original_audio_policy_configuration.xml"
INCLUDE='        <xi:include href="/vendor/etc/bluetooth_qti_audio_policy_configuration.xml"/>'

[ -f "$QTI" ] || fail "Не найден файл QTI policy: $QTI" "QTI policy file not found: $QTI"
if [ ! -f /vendor/lib/hw/audio.bluetooth_qti.default.so ] \
   && [ ! -f /vendor/lib64/hw/audio.bluetooth_qti.default.so ]; then
  fail "Не найдена библиотека QTI Bluetooth Audio HAL" "QTI Bluetooth Audio HAL library was not found"
fi
grep -Fq '<module name="bluetooth_qti" halVersion="2.0">' "$QTI" \
  || fail "QTI policy не объявляет bluetooth_qti" "QTI policy does not declare bluetooth_qti"

# If the old policy module is still mounted, use the original XML it backed up.
# Otherwise use the current vendor XML directly.
BASE="$SRC"
if ! grep -Fq '<module name="a2dp" halVersion="2.0">' "$BASE" || ! grep -Fq 'AUDIO_FORMAT_LHDC' "$BASE"; then
  if [ -f "$OLD_BACKUP" ] \
     && grep -Fq '<module name="a2dp" halVersion="2.0">' "$OLD_BACKUP" \
     && grep -Fq 'AUDIO_FORMAT_LHDC' "$OLD_BACKUP"; then
    BASE="$OLD_BACKUP"
  else
    fail "Не найдена исходная audio_policy_configuration.xml ожидаемой структуры. Отключите старые policy-модули и проверьте XML." "Could not find the original audio policy XML with the expected layout. Disable old policy modules and inspect the XML."
  fi
fi

mkdir -p "$(dirname "$DEST")" || fail "Не удалось создать каталог overlay" "Could not create the overlay directory"
cp -p "$BASE" "$BACKUP" || fail "Не удалось сохранить исходный XML" "Could not save the original XML"
cp -p "$BASE" "$DEST" || fail "Не удалось подготовить XML overlay" "Could not stage the XML overlay"

# Remove duplicate A2DP device ports and routes declared by primary.
sed -i \
  -e '/<devicePort tagName="BT A2DP Out"/,/<\/devicePort>/d' \
  -e '/<devicePort tagName="BT A2DP Headphones"/,/<\/devicePort>/d' \
  -e '/<devicePort tagName="BT A2DP Speaker"/,/<\/devicePort>/d' \
  "$DEST" || fail "Не удалось удалить дублирующие devicePort" "Could not remove duplicate A2DP device ports"

sed -i \
  -e '/<route type="mix" sink="BT A2DP Out"/,/\/>/d' \
  -e '/<route type="mix" sink="BT A2DP Headphones"/,/\/>/d' \
  -e '/<route type="mix" sink="BT A2DP Speaker"/,/\/>/d' \
  "$DEST" || fail "Не удалось удалить дублирующие route" "Could not remove duplicate A2DP routes"

# Remove the legacy a2dp module which had no matching loadable legacy HAL on this ROM.
sed -i \
  -e '/<module name="a2dp" halVersion="2.0">/,/<\/module>/d' \
  "$DEST" || fail "Не удалось удалить legacy a2dp module" "Could not remove the legacy a2dp module"

# Include the already-present vendor QTI policy exactly once.
TMP="$DEST.tmp"
awk -v inc="$INCLUDE" '
  /<\/modules>/ {
    if (!inserted) { print inc; inserted=1 }
  }
  { print }
  END { if (!inserted) exit 3 }
' "$DEST" > "$TMP" || fail "Не удалось добавить QTI include" "Could not add the QTI include"
mv "$TMP" "$DEST" || fail "Не удалось завершить XML overlay" "Could not finalize the XML overlay"

! grep -Fq '<module name="a2dp" halVersion="2.0">' "$DEST" \
  || fail "Legacy a2dp module остался в XML" "The legacy a2dp module remains in the XML"
! grep -Fq 'tagName="BT A2DP' "$DEST" \
  || fail "Остались дублирующие A2DP devicePort" "Duplicate A2DP device ports remain"
! grep -Fq 'sink="BT A2DP' "$DEST" \
  || fail "Остались дублирующие A2DP route" "Duplicate A2DP routes remain"
! grep -Fq 'AUDIO_FORMAT_LHDC' "$DEST" \
  || fail "Старая encoded LHDC-декларация осталась в primary" "The old encoded LHDC declaration remains in primary"
[ "$(grep -Fc "$INCLUDE" "$DEST")" -eq 1 ] \
  || fail "QTI include отсутствует или продублирован" "QTI include is missing or duplicated"
grep -Fq '</modules>' "$DEST" || fail "XML не содержит закрывающий modules" "XML is missing the closing modules element"

CTX="$(ls -Zd "$SRC" 2>/dev/null | awk '{print $1}')"
[ -n "$CTX" ] || fail "Не удалось получить SELinux-контекст исходного XML" "Could not read the source XML SELinux context"
chcon "$CTX" "$DEST" 2>/dev/null || fail "Не удалось применить SELinux-контекст" "Could not apply the SELinux context"
chown 0:0 "$DEST" 2>/dev/null
chmod 0644 "$DEST" || fail "Не удалось установить права XML" "Could not set XML permissions"

# Disable the three known standalone modules to prevent duplicate overlays/actions.
for OLD_ID in lhdc5_sweet_whitelist_fix lhdc_qti_policy_sweet lhdc_flag_test; do
  if [ -d "/data/adb/modules/$OLD_ID" ]; then
    touch "/data/adb/modules/$OLD_ID/disable"
    msg "Отключён старый модуль: $OLD_ID" "Disabled old module: $OLD_ID"
  fi
done

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$LIB32" 0 0 0644
set_perm "$LIB64" 0 0 0644
set_perm "$DEST" 0 0 0644

msg "Проверки устройства, библиотек и XML завершены." "Device, library and XML checks passed."
msg "Установлены whitelist-патч и QTI audio-policy overlay." "Whitelist patch and QTI audio-policy overlay are staged."
msg "Эксперимент offload выключен по умолчанию (offload_flag_test.conf=0)." "The offload experiment is disabled by default (offload_flag_test.conf=0)."
msg "Перезагрузите устройство для применения." "Reboot to apply the systemless overlays."
