# Заметки разработчика

## Проверенная конфигурация

| Свойство | Значение |
|---|---|
| Устройство | Redmi Note 12 Pro 4G |
| Модель | 2209116AG |
| Codename | sweet |
| SoC | Qualcomm SM7150 (board platform: sm6150) |
| Android / SDK | Android 13 / 33 |
| Сборка ROM | V816.0.34.0.THGMIXM |
| Проверенные наушники | OPPO Enco X3s |

Нельзя переносить модуль простой заменой имени устройства. Для другой прошивки нужно отдельно изучить Bluetooth-библиотеки, активный audio policy XML, SELinux-контекст, HAL и регистрацию сервисов.

## Структура репозитория и назначение файлов

- README.md / README.ru.md: инструкции пользователя на английском и русском.
- LICENSE: кастомная лицензия с атрибуцией и запретом коммерческого распространения без разрешения; не распространяет лицензию на vendor-бинарники.
- CHANGELOG.md и update.json: журнал версий и метаданные обновления Magisk.
- module/module.prop: ID, версия, автор и URL updateJson.
- module/customize.sh: строгая проверка устройства/сборки, преобразование QTI audio policy, проверка результата, SELinux-контекст и права; отключает известные старые отдельные модули.
- module/service.sh и module/offload_flag_test.conf: необязательный эксперимент с offload-свойством; выполняется только при значении 1.
- module/system/system_ext/lib и lib64: места, куда при сборке помещаются пропатченные библиотеки ARM32 и ARM64; проприетарные .so в исходный репозиторий не добавляются.
- module/META-INF: стандартная точка входа установщика Magisk для recovery ZIP.
- module/README.txt и SHA256SUMS.txt: памятка внутри архива и хэши пропатченных библиотек.
- tools/patch_whitelist.py: патчер инструкций с проверкой SHA-256.
- tools/build_module.py: сборка установочного ZIP.
- experiments/lhdc_flag_test/service.sh: архив исходного отдельного теста свойства.
- docs/RESEARCH и docs/PORTING: история диагностики и памятка по переносу.

Файл module/system/vendor/etc/audio/audio_policy_configuration.xml формируется установщиком на телефоне. Это не универсальный статический XML.

## Патч whitelist в Qualcomm

В Bluetooth-библиотеке Qualcomm была проверка is_support_lhdc5(), которая на тестируемой сборке отклоняла product sweet. Патч меняет только булев результат в конкретной инструкции возврата. Он не добавляет энкодер, HAL или битрейт.

| ABI | Overlay-путь | Смещение файла | Изменение | SHA-256 оригинала | SHA-256 патча |
|---|---|---:|---|---|---|
| ARM64 | system/system_ext/lib64/libbluetooth_qti.so | 0x48E228 | CSET W0, EQ -> MOV W0, #1 | 4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734 | 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 |
| ARM32 Thumb | system/system_ext/lib/libbluetooth_qti.so | 0x2EB9C2 | Результат bool -> MOVS R0,#1; NOP; NOP | 6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e | a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff |

Байты замены: ARM64 20 00 80 52; ARM32 Thumb 01 20 00 BF 00 BF. Патчер откажется работать при несовпадении SHA исходного файла и проверяет хэш результата. Эти смещения нельзя применять к библиотекам другой прошивки.

### Повторная сборка из файлов телефона

Сначала отключите старый whitelist overlay, чтобы adb pull прочитал исходные системные библиотеки. Подтвердите пути на устройстве; проверенные overlay-пути — /system_ext/lib и /system_ext/lib64.

~~~sh
adb pull /system_ext/lib/libbluetooth_qti.so ./libbluetooth_qti32.so
adb pull /system_ext/lib64/libbluetooth_qti.so ./libbluetooth_qti64.so
sha256sum libbluetooth_qti32.so libbluetooth_qti64.so
python tools/patch_whitelist.py --arm32 libbluetooth_qti32.so --arm64 libbluetooth_qti64.so --out-dir patched
python tools/build_module.py --arm32 libbluetooth_qti32.so --arm64 libbluetooth_qti64.so --output dist/LHDC_Xiaomi_Sweet_Unified.zip
~~~

Публичный репозиторий не содержит Qualcomm .so. Установочный архив для исходного телефона собран с пропатченными библиотеками из предоставленного пользователем архива; воспроизводимый builder принимает оригиналы, повторяет бинарные изменения и проверяет те же результаты. Если SHA исходника отличается, остановитесь и изучите новую библиотеку, не подбирайте смещения наугад.

## Исправление QTI audio policy

### Исходная проблема

В активном XML аудиополитики одновременно присутствовали legacy-модуль a2dp и дублирующие A2DP output-порты/маршруты в primary. На тестируемой прошивке legacy A2DP HAL не загружался: handle был 0. При этом существовали:

- /vendor/etc/bluetooth_qti_audio_policy_configuration.xml
- /vendor/lib/hw/audio.bluetooth_qti.default.so и/или /vendor/lib64/hw/audio.bluetooth_qti.default.so

QTI policy объявляет модуль bluetooth_qti с PCM A2DP-портами и маршрутами. LHDC кодируется Bluetooth software encoder, поэтому этому XML не нужно объявлять сжатый выходной формат LHDC.

### Что делает customize.sh

1. Проверяет ro.product.device=sweet, модель 2209116AG, SDK 33 и сборку V816.0.34.0.THGMIXM.
2. Проверяет наличие vendor QTI policy и соответствующего Audio HAL.
3. Берёт исходник из /vendor/etc/audio/audio_policy_configuration.xml либо backup старого lhdc_qti_policy_sweet, если старый overlay ещё смонтирован.
4. Удаляет известные дублирующие A2DP devicePort и многострочные self-closing route из primary.
5. Удаляет блок legacy-модуля a2dp.
6. Вставляет один xi:include для /vendor/etc/bluetooth_qti_audio_policy_configuration.xml перед закрывающим modules.
7. Проверяет, что старый модуль, дублирующие порты/маршруты и старая encoded LHDC-декларация удалены, а QTI include встречается ровно один раз.
8. Размещает результат в system/vendor/etc/audio/audio_policy_configuration.xml, применяет исходный SELinux-контекст и права root:root 0644.

Реальные файлы /vendor не изменяются. VINTF не трогается. QTI XML подключается из vendor через XInclude.

### Неудачные первые попытки

Ранние policy-модули v1.0.0–v1.0.2 неправильно задавали диапазоны удаления многострочного XML в sed. Дубли маршрутов могли оставаться либо удалялся не тот блок; пропадал звук в наушниках и динамике. Эти версии нужно оставить отключёнными. В v1.0.3 были исправлены диапазоны (devicePort до </devicePort>, самозакрывающийся route до />), добавлена проверка результата и включена штатная QTI policy. Именно эта логика перенесена в единый модуль.

## Эксперимент A2DP offload

Отдельный lhdc_flag_test выполнял resetprop -n -p persist.bluetooth.a2dp_offload.disabled true и записывал значение до/после. Нет доказательств, что он включает аппаратный LHDC offload или повышает битрейт. В едином модуле эксперимент включается только через offload_flag_test.conf (по умолчанию 0). Он может влиять на другие Bluetooth-кодеки. Не путайте A2dpOffloadEnabled: true (общий статус адаптера/службы) с наличием LHDC в offload capability list. В наблюдаемых логах было сообщение, что LHDC не включён в offload, и использовался программный энкодер.

## Проверка после установки

Подключите Enco X3s, включите музыку и выполните:

~~~sh
adb shell dumpsys media.audio_policy > audio_policy.txt
adb shell dumpsys media.audio_flinger > audio_flinger.txt
adb shell dumpsys bluetooth_manager > bluetooth.txt
adb logcat -d -v threadtime > logcat.txt
~~~

Ищите ненулевой handle модуля bluetooth_qti, доступный A2DP output, устройство AudioFlinger AUDIO_DEVICE_OUT_BLUETOOTH_A2DP, состояние LHDC V5 и выдачу пакетов a2dp_vendor_lhdcv5_encoder. Один успешный снимок показывал PCM 48 кГц, 24-bit packed, stereo и отсутствие HAL write errors. Это доказывает software-encoded LHDC A2DP путь, но не конкретный битрейт.

## Ограничения

- При использовании единого модуля старые lhdc5_sweet_whitelist_fix и lhdc_qti_policy_sweet нужно отключить/удалить.
- Старый сломанный LHDC_A2DP_Policy_Fix_sweet_v1.0 должен оставаться отключённым.
- Не копируйте эти библиотеки на другое устройство или ROM.
- Не редактируйте /vendor или VINTF в качестве обходного пути.
- Упаковка Magisk: https://topjohnwu.github.io/Magisk/guides.html
- Android A2DP Developer options controller: https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android13-release/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java
