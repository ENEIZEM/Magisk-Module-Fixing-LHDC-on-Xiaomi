#!/system/bin/sh

# LHDC V5 compatibility installer for Redmi Note 12 Pro 4G (sweet).
# Changes are systemless Magisk overlays. No vendor files or VINTF are edited.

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

msg "LHDC V5 Fix для Xiaomi sweet — установка" "LHDC V5 Fix for Xiaomi sweet — installer"
msg " " " "

DEVICE="$(getprop ro.product.device)"
MODEL="$(getprop ro.product.model)"
SDK="$(getprop ro.build.version.sdk)"
BUILD="$(getprop ro.build.version.incremental)"
SOC="$(getprop ro.soc.model)"
PLATFORM="$(getprop ro.board.platform)"

[ "$DEVICE" = "sweet" ] || fail "Предназначен для sweet (обнаружено: $DEVICE)" "Target is sweet (found: $DEVICE)"
[ "$MODEL" = "2209116AG" ] || fail "Ожидалась модель 2209116AG (обнаружено: $MODEL)" "Expected model 2209116AG (found: $MODEL)"
[ "$SDK" = "33" ] || fail "Ожидался Android 13 / SDK 33 (обнаружено: $SDK)" "Expected Android 13 / SDK 33 (found: $SDK)"
[ "$BUILD" = "V816.0.34.0.THGMIXM" ] || fail "Сборка не проверена: $BUILD" "Firmware build is not validated: $BUILD"
[ "$SOC" = "SM7150" ] || fail "Ожидался SoC SM7150 (обнаружено: $SOC)" "Expected SoC SM7150 (found: $SOC)"
[ "$PLATFORM" = "sm6150" ] || fail "Ожидалась платформа sm6150 (обнаружено: $PLATFORM)" "Expected platform sm6150 (found: $PLATFORM)"

# Exact source and output digests from the tested ROM. Unknown vendor builds are rejected.
ARM32_ORIG_SHA="6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e"
ARM32_PATCH_SHA="a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff"
ARM64_ORIG_SHA="4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734"
ARM64_PATCH_SHA="6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14"
sha256_of() { sha256sum "$1" 2>/dev/null | awk '{print $1}'; }
find_supported() {
  expected_original="$1"
  expected_patched="$2"
  shift 2
  for candidate in "$@"; do
    [ -s "$candidate" ] || continue
    actual="$(sha256_of "$candidate")"
    if [ "$actual" = "$expected_original" ] || [ "$actual" = "$expected_patched" ]; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  return 1
}
set -- /vendor/lib/libbluetooth_qti.so /system/vendor/lib/libbluetooth_qti.so /odm/lib/libbluetooth_qti.so /product/lib/libbluetooth_qti.so /system_ext/lib/libbluetooth_qti.so /system/lib/libbluetooth_qti.so
SRC32="$(find_supported "$ARM32_ORIG_SHA" "$ARM32_PATCH_SHA" "$@")" \
  || fail "Не найдена ARM32 libbluetooth_qti.so с одним из известных SHA-256. Никакие библиотеки не изменены." "Could not find an ARM32 libbluetooth_qti.so with a known SHA-256. No libraries were changed."
set -- /vendor/lib64/libbluetooth_qti.so /system/vendor/lib64/libbluetooth_qti.so /odm/lib64/libbluetooth_qti.so /product/lib64/libbluetooth_qti.so /system_ext/lib64/libbluetooth_qti.so /system/lib64/libbluetooth_qti.so
SRC64="$(find_supported "$ARM64_ORIG_SHA" "$ARM64_PATCH_SHA" "$@")" \
  || fail "Не найдена ARM64 libbluetooth_qti.so с одним из известных SHA-256. Никакие библиотеки не изменены." "Could not find an ARM64 libbluetooth_qti.so with a known SHA-256. No libraries were changed."
LIB32="$MODPATH/system/system_ext/lib/libbluetooth_qti.so"
LIB64="$MODPATH/system/system_ext/lib64/libbluetooth_qti.so"
mkdir -p "$(dirname "$LIB32")" "$(dirname "$LIB64")" \
  || fail "Не удалось создать каталоги библиотек" "Could not create library overlay directories"
cp "$SRC32" "$LIB32" || fail "Не удалось скопировать ARM32 библиотеку" "Could not copy the ARM32 library"
cp "$SRC64" "$LIB64" || fail "Не удалось скопировать ARM64 библиотеку" "Could not copy the ARM64 library"
# Apply a patch only if the located copy is still original. If an older module
# already exposes the exact patched hash, reuse that verified result.
if [ "$(sha256_of "$LIB32")" = "$ARM32_ORIG_SHA" ]; then
  printf '\001\040\000\277\000\277' | dd of="$LIB32" bs=1 seek=$((0x2EB9C2)) conv=notrunc 2>/dev/null \
    || fail "Не удалось применить ARM32 whitelist-патч" "Could not apply the ARM32 whitelist patch"
fi
if [ "$(sha256_of "$LIB64")" = "$ARM64_ORIG_SHA" ]; then
  printf '\040\000\200\122' | dd of="$LIB64" bs=1 seek=$((0x48E228)) conv=notrunc 2>/dev/null \
    || fail "Не удалось применить ARM64 whitelist-патч" "Could not apply the ARM64 whitelist patch"
fi
[ "$(sha256_of "$LIB32")" = "$ARM32_PATCH_SHA" ] \
  || fail "Итоговый SHA-256 ARM32 не совпал; установка остановлена" "ARM32 patched SHA-256 mismatch; installation stopped"
[ "$(sha256_of "$LIB64")" = "$ARM64_PATCH_SHA" ] \
  || fail "Итоговый SHA-256 ARM64 не совпал; установка остановлена" "ARM64 patched SHA-256 mismatch; installation stopped"
CTX32="$(ls -Zd "$SRC32" 2>/dev/null | awk '{print $1}')"
CTX64="$(ls -Zd "$SRC64" 2>/dev/null | awk '{print $1}')"
[ -n "$CTX32" ] && chcon "$CTX32" "$LIB32" 2>/dev/null \
  || fail "Не удалось выставить SELinux-контекст ARM32 библиотеки" "Could not apply the ARM32 library SELinux context"
[ -n "$CTX64" ] && chcon "$CTX64" "$LIB64" 2>/dev/null \
  || fail "Не удалось выставить SELinux-контекст ARM64 библиотеки" "Could not apply the ARM64 library SELinux context"
chown 0:0 "$LIB32" "$LIB64" 2>/dev/null
chmod 0644 "$LIB32" "$LIB64" || fail "Не удалось установить права библиотек" "Could not set library permissions"

# 1) Restore the first fix in the main module:
#    systemless-copy sweet.xml and change only support_lhdc=false -> true.
#    support_lhdc_offload is deliberately not added or modified.
FEATURE_SRC="/product/etc/device_features/sweet.xml"
FEATURE_DEST="$MODPATH/system/product/etc/device_features/sweet.xml"
[ -f "$FEATURE_SRC" ] || fail "Не найден $FEATURE_SRC" "Missing $FEATURE_SRC"

mkdir -p "$(dirname "$FEATURE_DEST")" || fail "Не удалось создать каталог device_features" "Could not create device_features overlay directory"
cp -p "$FEATURE_SRC" "$FEATURE_DEST" || fail "Не удалось скопировать sweet.xml" "Could not copy sweet.xml"

FLAG_FALSE_COUNT="$(grep -Fc '<bool name="support_lhdc">false</bool>' "$FEATURE_DEST")"
FLAG_TRUE_COUNT="$(grep -Fc '<bool name="support_lhdc">true</bool>' "$FEATURE_DEST")"

if [ "$FLAG_FALSE_COUNT" -eq 1 ] && [ "$FLAG_TRUE_COUNT" -eq 0 ]; then
  sed -i 's#<bool name="support_lhdc">false</bool>#<bool name="support_lhdc">true</bool>#' "$FEATURE_DEST" \
    || fail "Не удалось изменить support_lhdc" "Could not change support_lhdc"
elif [ "$FLAG_FALSE_COUNT" -eq 0 ] && [ "$FLAG_TRUE_COUNT" -eq 1 ]; then
  : # Already enabled in the input XML.
else
  fail "В sweet.xml ожидался ровно один support_lhdc=false или support_lhdc=true; файл не изменён" "Expected exactly one support_lhdc=false or support_lhdc=true entry; refusing unexpected XML"
fi

grep -Fq '<bool name="support_lhdc">true</bool>' "$FEATURE_DEST" \
  || fail "Проверка support_lhdc=true не пройдена" "support_lhdc=true validation failed"

FEATURE_CONTEXT="$(ls -Zd "$FEATURE_SRC" 2>/dev/null | awk '{print $1}')"
[ -n "$FEATURE_CONTEXT" ] || fail "Не удалось получить SELinux-контекст sweet.xml" "Could not read sweet.xml SELinux context"
chcon "$FEATURE_CONTEXT" "$FEATURE_DEST" 2>/dev/null \
  || fail "Не удалось применить SELinux-контекст sweet.xml" "Could not apply sweet.xml SELinux context"
chown 0:0 "$FEATURE_DEST" 2>/dev/null
chmod 0644 "$FEATURE_DEST" || fail "Не удалось выставить права sweet.xml" "Could not set sweet.xml permissions"

# 2) Build the known-working QTI audio-policy routing overlay.
SRC="/vendor/etc/audio/audio_policy_configuration.xml"
QTI="/vendor/etc/bluetooth_qti_audio_policy_configuration.xml"
DEST="$MODPATH/system/vendor/etc/audio/audio_policy_configuration.xml"
BACKUP="$MODPATH/original_audio_policy_configuration.xml"
OLD_BACKUP="/data/adb/modules/lhdc_qti_policy_sweet/original_audio_policy_configuration.xml"
INCLUDE='        <xi:include href="/vendor/etc/bluetooth_qti_audio_policy_configuration.xml"/>'

[ -f "$SRC" ] || fail "Не найдена активная аудиополитика: $SRC" "Active audio policy not found: $SRC"
[ -f "$QTI" ] || fail "Не найдена QTI policy: $QTI" "QTI policy not found: $QTI"
grep -Fq '<module name="bluetooth_qti" halVersion="2.0">' "$QTI" \
  || fail "В QTI XML отсутствует bluetooth_qti" "QTI XML does not declare bluetooth_qti"

if [ ! -f /vendor/lib/hw/audio.bluetooth_qti.default.so ] \
   && [ ! -f /vendor/lib64/hw/audio.bluetooth_qti.default.so ]; then
  fail "Не найдена библиотека QTI Bluetooth Audio HAL" "QTI Bluetooth Audio HAL library was not found"
fi

BASE="$SRC"
if ! grep -Fq '<module name="a2dp" halVersion="2.0">' "$BASE" \
   || ! grep -Fq 'AUDIO_FORMAT_LHDC' "$BASE"; then
  if [ -f "$OLD_BACKUP" ] \
     && grep -Fq '<module name="a2dp" halVersion="2.0">' "$OLD_BACKUP" \
     && grep -Fq 'AUDIO_FORMAT_LHDC' "$OLD_BACKUP"; then
    BASE="$OLD_BACKUP"
  else
    fail "Не найдена исходная audio_policy_configuration.xml ожидаемой структуры. Отключите старые policy-модули и проверьте XML." "Could not find the original audio policy XML with the expected layout. Disable old policy modules and inspect the XML."
  fi
fi

grep -Fq '<module name="primary" halVersion="2.0">' "$BASE" \
  || fail "В исходном XML отсутствует primary" "The source XML has no primary module"
grep -Fq 'AUDIO_FORMAT_LHDC' "$BASE" \
  || fail "В исходном XML не найдена ожидаемая legacy LHDC-декларация" "The expected legacy LHDC declaration is missing"
grep -Fq 'xmlns:xi=' "$BASE" \
  || fail "В исходном XML отсутствует XML namespace xi" "The source XML does not declare the xi namespace"
if grep -Fq 'xi:include href="/vendor/etc/bluetooth_qti_audio_policy_configuration.xml"' "$BASE"; then
  fail "QTI policy уже подключена — защита от дублирующего include" "QTI policy is already included; refusing a duplicate"
fi

# Confirm that the QTI XML contains the three outputs that will be removed from primary.
for tag in "BT A2DP Out" "BT A2DP Headphones" "BT A2DP Speaker"; do
  grep -Fq "tagName=\"$tag\"" "$QTI" || fail "В QTI XML отсутствует выход $tag" "QTI XML is missing output $tag"
  grep -Fq "sink=\"$tag\"" "$QTI" || fail "В QTI XML отсутствует маршрут $tag" "QTI XML is missing route $tag"
done

mkdir -p "$(dirname "$DEST")" || fail "Не удалось создать каталог audio policy" "Could not create audio policy overlay directory"
cp -p "$BASE" "$BACKUP" || fail "Не удалось сохранить исходный XML" "Could not back up source XML"
cp -p "$BASE" "$DEST" || fail "Не удалось подготовить XML overlay" "Could not stage audio policy XML"

# Remove the three duplicated A2DP output ports from primary.
sed -i \
  -e '/<devicePort tagName="BT A2DP Out"/,/<\/devicePort>/d' \
  -e '/<devicePort tagName="BT A2DP Headphones"/,/<\/devicePort>/d' \
  -e '/<devicePort tagName="BT A2DP Speaker"/,/<\/devicePort>/d' \
  "$DEST" || fail "Не удалось удалить дублирующие devicePort" "Could not remove duplicate devicePort blocks"

# The vendor routes are multi-line and self-closing; stop at />.
sed -i \
  -e '/<route type="mix" sink="BT A2DP Out"/,/\/>/d' \
  -e '/<route type="mix" sink="BT A2DP Headphones"/,/\/>/d' \
  -e '/<route type="mix" sink="BT A2DP Speaker"/,/\/>/d' \
  "$DEST" || fail "Не удалось удалить дублирующие route" "Could not remove duplicate routes"

# Remove the legacy a2dp module; this ROM uses the QTI Bluetooth Audio HAL path.
sed -i \
  -e '/<module name="a2dp" halVersion="2.0">/,/<\/module>/d' \
  "$DEST" || fail "Не удалось удалить legacy a2dp module" "Could not remove legacy a2dp module"

TMP="$DEST.tmp"
awk -v inc="$INCLUDE" '
  /<\/modules>/ {
    if (!inserted) {
      print inc
      inserted = 1
    }
  }
  { print }
  END { if (!inserted) exit 3 }
' "$DEST" > "$TMP" || fail "Не удалось добавить QTI include" "Could not insert QTI include"
mv "$TMP" "$DEST" || fail "Не удалось завершить XML overlay" "Could not finalize audio policy overlay"

# Validate exact outputs, rather than broadly searching for "BT A2DP":
# the primary module may legitimately retain BT A2DP In.
grep -Fq '<module name="a2dp" halVersion="2.0">' "$DEST" \
  && fail "Legacy a2dp module остался в XML" "Legacy a2dp module remains in the XML"
for tag in "BT A2DP Out" "BT A2DP Headphones" "BT A2DP Speaker"; do
  grep -Fq "tagName=\"$tag\"" "$DEST" \
    && fail "Дублирующий порт $tag остался в primary" "Duplicate primary port $tag remains"
  grep -Fq "sink=\"$tag\"" "$DEST" \
    && fail "Дублирующий маршрут $tag остался в primary" "Duplicate primary route $tag remains"
done
grep -Fq 'AUDIO_FORMAT_LHDC' "$DEST" \
  && fail "Старая encoded LHDC-декларация осталась в primary" "The old encoded LHDC declaration remains in primary"
[ "$(grep -Fc "$INCLUDE" "$DEST")" -eq 1 ] \
  || fail "QTI include отсутствует или продублирован" "QTI include is missing or duplicated"
grep -Fq '</modules>' "$DEST" || fail "XML не содержит закрывающий modules" "XML is missing the closing modules tag"

POLICY_CONTEXT="$(ls -Zd "$SRC" 2>/dev/null | awk '{print $1}')"
[ -n "$POLICY_CONTEXT" ] || fail "Не удалось получить SELinux-контекст исходного XML" "Could not read source policy SELinux context"
chcon "$POLICY_CONTEXT" "$DEST" 2>/dev/null \
  || fail "Не удалось применить SELinux-контекст аудиополитики" "Could not apply audio policy SELinux context"
chown 0:0 "$DEST" 2>/dev/null
chmod 0644 "$DEST" || fail "Не удалось установить права аудиополитики" "Could not set audio policy permissions"

# Disable legacy standalone module IDs only after every new overlay has been prepared.
for OLD_ID in lhdc5_sweet_whitelist_fix lhdc_qti_policy_sweet lhdc_flag_test; do
  if [ -d "/data/adb/modules/$OLD_ID" ]; then
    touch "/data/adb/modules/$OLD_ID/disable"
    msg "Отключён старый модуль: $OLD_ID" "Disabled previous module: $OLD_ID"
  fi
done

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$LIB32" 0 0 0644
set_perm "$LIB64" 0 0 0644
set_perm "$FEATURE_DEST" 0 0 0644
set_perm "$DEST" 0 0 0644

msg "1/3: support_lhdc=true установлен systemless; support_lhdc_offload не изменялся." "1/3: support_lhdc=true staged systemlessly; support_lhdc_offload was not changed."
msg "2/3: ARM32/ARM64 Qualcomm LHDC V5 whitelist исправлен и проверен." "2/3: ARM32/ARM64 Qualcomm LHDC V5 whitelist patched and verified."
msg "3/3: A2DP-маршрутизация подключена через штатный bluetooth_qti HAL." "3/3: A2DP routing is connected through the existing bluetooth_qti HAL."
msg "Флаги аппаратной разгрузки Bluetooth A2DP не изменялись." "Bluetooth A2DP hardware-offload settings were not changed."
msg "Перезагрузите устройство, затем подключите наушники заново." "Reboot, then reconnect the headset."
