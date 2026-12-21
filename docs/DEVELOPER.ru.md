**Языки**: [English](DEVELOPER.md) | [Русский](DEVELOPER.ru.md)

# Заметки разработчика

## Проверенная конфигурация

| Свойство | Значение |
|---|---|
| Устройство | Redmi Note 12 Pro 4G |
| Модель | 2209116AG |
| Codename | sweet |
| SoC | Qualcomm SM7150 |
| Board platform | sm6150 |
| Android / SDK | Android 13 / 33 |
| Сборка ROM | V816.0.34.0.THGMIXM |
| Наушники | OPPO Enco X3s |

Нельзя переносить модуль простой заменой имени устройства. Для другой прошивки нужно заново изучить Bluetooth-библиотеки, XML аудиополитики, HAL, VINTF-регистрацию, SELinux-контексты и хэши сборки.

## Структура репозитория

- `README.md`, `README.ru.md`: пользовательская документация на двух языках.
- `module/module.prop`: ID, версия, авторы и URL updateJson.
- `module/customize.sh`: проверки точной модели/сборки; overlay feature-флага; преобразование QTI audio policy; проверка XML; SELinux-контекст и права; отключение старых отдельных модулей.
- `module/system/system_ext/lib` и `lib64`: места для пропатченных ARM32/ARM64 `libbluetooth_qti.so`. Проприетарные библиотеки в исходном репозитории не хранятся.
- `module/META-INF`: точка входа установщика Magisk для recovery ZIP.
- `module/README.txt`, `module/SHA256SUMS.txt`: памятка внутри архива и хэши библиотек.
- `tools/patch_whitelist.py`: патчер с проверкой SHA-256.
- `tools/build_module.py`: сборщик Magisk ZIP из оригинальных библиотек телефона.
- `experiments/lhdc_flag_test/service.sh`: архив старого эксперимента с offload-свойством; в обычный модуль не устанавливается и описан как неудачный тест.
- `docs/RESEARCH.ru.md`: полная история диагностики, команды и текущее состояние битрейта.
- `docs/PORTING.ru.md`: порядок исследования другого устройства.

Файл `system/vendor/etc/audio/audio_policy_configuration.xml` формируется установщиком на телефоне из XML конкретной прошивки. Это не универсальный статический policy-файл.

## Исправление 1: feature flag Xiaomi

В оригинальном `/product/etc/device_features/sweet.xml` было:

```xml
<bool name="support_lhdc">false</bool>
```

Параметра `support_lhdc_offload` в этом файле не было. Первый эксперимент скопировал XML в Magisk overlay и изменил только `support_lhdc` на `true`. После перезагрузки локальные приоритеты кодеков изменились: вместо только LHDC V5/V1 (8104/8101) появились LHDC V5/V1/V3/V2 (20001/15001/14001/13001). Но Enco X3s всё ещё не согласовывали LHDC. На этой прошивке feature flag необходим, но сам по себе недостаточен.

Теперь основной модуль выполняет ту же однострочную подмену systemlessly. `support_lhdc_offload` не добавляется: отсутствие параметра не означает, что его нужно включить; это отдельная настройка offload-возможности.

## Исправление 2: Qualcomm LHDC V5 whitelist

### Диагностика

HCI/AVDTP-трасса показала, что Enco X3s объявляет третью SEP для LHDC V5 помимо SBC и AAC. Ответ LHDC содержал vendor ID `0x0000053A` (Savitech), codec ID `0x4C35` (LHDC V5) и корректный байт версии V5 `0x11`. Телефон запрашивал возможности этой SEP, но до патча не отправлял для LHDC команду `SET_CONFIGURATION`: сначала настраивал SBC, затем AAC.

В Qualcomm Bluetooth-библиотеке была функция `is_support_lhdc5()`, сравнивавшая `ro.product.device` с зашитым списком из 19 имён:

```
nuwa, fuxi, socrates, mondrian, ishtar, ishtarin, babylon,
marble, marblein, liuqin, yudi, thor, unicorn, mayfly,
diting, zizhan, cupid, zeus, ingres
```

Кодового имени `sweet` в списке не было. Результат функции использовался при разборе endpoint LHDC V5. Патч меняет результат этой проверки, чтобы код не отвергал устройство на этапе allowlist. Он не добавляет энкодер и не реализует LHDC заново — только обходит проверку имени продукта. Поэтому установщик жёстко ограничен точной проверенной моделью и сборкой.

### Бинарные изменения

| ABI | Overlay-путь | Смещение файла | Изменение инструкции | SHA-256 оригинала | SHA-256 патча |
|---|---|---:|---|---|---|
| ARM64 | `system/system_ext/lib64/libbluetooth_qti.so` | `0x48E228` | `CSET W0, EQ` → `MOV W0, #1` | `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734` | `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14` |
| ARM32 Thumb | `system/system_ext/lib/libbluetooth_qti.so` | `0x2EB9C2` | возврат bool → `MOVS R0,#1; NOP; NOP` | `6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e` | `a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff` |

Байты замены: ARM64 `20 00 80 52`; ARM32 Thumb `01 20 00 BF 00 BF`.

Патчер откажется работать с неизвестным исходным хэшем, проверяет границы смещения и сверяет итоговый хэш. Нельзя копировать смещения на другую сборку.

### Повторная сборка

Перед извлечением оригиналов отключите старый whitelist overlay:

```sh
adb pull /system_ext/lib/libbluetooth_qti.so ./libbluetooth_qti32.so
adb pull /system_ext/lib64/libbluetooth_qti.so ./libbluetooth_qti64.so
sha256sum libbluetooth_qti32.so libbluetooth_qti64.so
python tools/patch_whitelist.py --arm32 libbluetooth_qti32.so --arm64 libbluetooth_qti64.so --out-dir patched
python tools/build_module.py --arm32 libbluetooth_qti32.so --arm64 libbluetooth_qti64.so --output dist/LHDC_Xiaomi_Sweet.zip
```

Сборщик ожидает нетронутые оригиналы именно проверенной ROM. Если любой хэш отличается, остановитесь и изучите ELF/disassembly новой библиотеки, а не подбирайте смещения вслепую. Проприетарные Qualcomm .so не хранятся в публичном исходном репозитории.

## Исправление 3: QTI A2DP audio-policy routing

### Исходная проблема

В активной аудиополитике был старый модуль `a2dp`, дублирующие A2DP output device ports/routes под `primary` и encoded LHDC-объявление. Legacy A2DP HAL на этой сборке не загружался (handle 0). При этом в телефоне были QTI XML и HAL:

- `/vendor/etc/bluetooth_qti_audio_policy_configuration.xml`
- `/vendor/lib/hw/audio.bluetooth_qti.default.so`
- `/vendor/lib64/hw/audio.bluetooth_qti.default.so` (если есть)

QTI policy объявляет `bluetooth_qti` с PCM A2DP ports/routes. Кодирование LHDC выполняется программным Bluetooth encoder, поэтому маршрут передаёт PCM; policy не обязана объявлять отдельный сжатый LHDC mixPort.

### Что делает текущий установщик

1. Берёт `/vendor/etc/audio/audio_policy_configuration.xml` либо оригинальный backup старого policy-модуля, если его overlay ещё подключён.
2. Удаляет три дублирующих A2DP output `devicePort` из `primary` (Out, Headphones, Speaker).
3. Удаляет соответствующие многострочные самозакрывающиеся `route`, останавливаясь на `/>`.
4. Удаляет legacy-блок `<module name="a2dp" ...>`.
5. Добавляет ровно один XInclude для `/vendor/etc/bluetooth_qti_audio_policy_configuration.xml` перед `</modules>`.
6. Проверяет, что нужные выходы присутствуют в vendor QTI policy, дубли/legacy-модуль отсутствуют в primary, а include встречается один раз.
7. Записывает Magisk overlay в `system/vendor/etc/audio/`, применяет SELinux-контекст исходного файла и права root:root 0644.

### Ошибки первых попыток

Первая попытка исправления маршрутов неправильно переместила A2DP routes в `primary`. Из-за этого аудиовыход менялся: звук шёл на динамик телефона, а не в Bluetooth-наушники. В первых ZIP-версиях policy также были неправильные многострочные диапазоны `sed`; они могли оставить дубли или удалить не тот блок, из-за чего пропадал звук и в наушниках, и в динамике.

Эти версии были отброшены. Рабочая трансформация — исправленное поведение v1.0.3: удалить дубли из primary, убрать незагружаемый legacy-модуль и включить штатную vendor QTI policy. Текущий установщик выполняет именно эту последовательность с явной проверкой результата. Старые policy ZIP должны оставаться отключёнными.

## A2DP hardware offload: два эксперимента, не входящие в модуль

Мы тестировали пункт Developer options «Отключить аппаратную разгрузку Bluetooth A2DP». В том раннем тесте полезного изменения LHDC не произошло, а Bluetooth dump по-прежнему показывал `A2dpOffloadEnabled: true`.

Отдельно Magisk service script принудительно устанавливал:

```sh
resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
```

Это изменяло общий Bluetooth-статус на `A2dpOffloadEnabled: false`, но музыкальный звук с телефона переставал идти в наушники (внутренние сигналы/пищание наушников продолжали работать). После возврата свойства в false и отключения service script звук восстановился. Это отдельные эксперименты; в диалоге не было доказано, что пункт Developer options и это свойство реализованы одним и тем же способом.

Поэтому принудительное свойство не включено в обычный модуль. Текущий модуль не меняет ни Developer options, ни vendor offload properties. Сам факт, что LHDC не включён в offload, не означает, что нужно отключать общий A2DP offload: проверенный software-LHDC-путь работал при `A2dpOffloadEnabled: true`.

## Runtime-проверка

Подключите Enco X3s, включите музыку и выполните:

```sh
adb shell dumpsys bluetooth_manager > bluetooth.txt
adb shell dumpsys media.audio_policy > audio_policy.txt
adb shell dumpsys media.audio_flinger > audio_flinger.txt
adb logcat -d -v threadtime > logcat.txt
```

Работа была подтверждена следующими признаками:
- `codecName:LHDC V5`, тип 19, 48 кГц, 24 бит, stereo.
- Ненулевой handle у `bluetooth_qti` в audio policy (один снимок показывал handle 34).
- Активный выход AudioFlinger `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP`.
- PCM_24_BIT_PACKED, 48 кГц, stereo поступал в audio HAL без ошибок записи.
- `a2dp_vendor_lhdcv5_encoder` читал PCM и выдавал закодированные пакеты.

Это доказывает software-encoding путь LHDC V5, но не конкретный битрейт. См. [журнал исследования](RESEARCH.ru.md) для последнего замера битрейта и нерешённой задачи.

## Источники

- [Руководство по Magisk modules](https://topjohnwu.github.io/Magisk/guides.html)
- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [Android 13 BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)
