**Языки**: [English](NATIVE_LIBRARY_MAP.md) | [Русский](NATIVE_LIBRARY_MAP.ru.md)

# Карта Bluetooth-библиотек и нативного пути LHDC V5

## Целевая конфигурация

- Устройство: Redmi Note 12 Pro 4G, модель `2209116AG`, codename `sweet`.
- SoC: Qualcomm SM7150; board platform `sm6150`.
- ОС: Android 13 / SDK 33.
- ROM: HyperOS `V816.0.34.0.THGMIXM`.

Все пути и смещения привязаны к этой сборке. Перед применением на другой прошивке нужно повторно проверить файлы, SHA-256, ABI и код.

## Рабочая схема обработки запроса

~~~text
Developer options / Settings
  -> BluetoothA2dpConfigStore
  -> BluetoothA2dp.setCodecConfigPreference()
  -> Bluetooth service:
       A2dpService / A2dpCodecConfig / A2dpNativeInterface
  -> libbluetooth_qti_jni.so (JNI boundary)
  -> libbluetooth_qti.so (QTI A2DP / LHDC V5 config parsing and normalization)
       -> zero-limit max/min normalization
  -> liblhdcv5BT_enc.so (LHDC V5 encoder API)
  -> liblhdcv5.so (LHDC V5 codec backend)
  -> encoded A2DP media packets
~~~

Это рабочая карта для дальнейшего исследования, а не утверждение, что каждый переход уже дизассемблирован до конкретного native call site. Java/JNI-передача и активная codec configuration проверялись runtime-хуками; native call graph предстоит подтвердить через import/relocation tables и трассировку функций.

Отдельно существуют Bluetooth Audio HIDL/AIDL interface libraries и HCI HAL. Они обеспечивают интерфейс аудиопровайдера и транспорт к контроллеру, но не являются местом выбора качества LHDC V5.

## Bluetooth HAL и interface libraries

Все пять файлов — ELF64 AArch64; их назначение сопоставлено с runtime-путями и символами системных библиотек.

| Файл в репозитории | Фактический путь на устройстве | Роль | Влияние на битрейт |
|---|---|---|---|
| `bluetooth_impl_qti.so` | `/vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so` | Qualcomm HCI HAL implementation: HCI UART transport, controller firmware download, transport/power/QMI и связь с Bluetooth-контроллером. Работает в отдельном процессе `android.hardware.bluetooth@1.0-service-qti`. | Не выбирает `LOW_256`, `HIGH` или фиксированный bitrate LHDC. Может влиять на устойчивость/пропускную способность Bluetooth-транспорта в целом, но это не целевая точка для исправления codec quality mapping. |
| `libbluetooth_qti_jni.so` | `/system/lib64/libbluetooth_qti_jni.so` | JNI-мост между Java Bluetooth service и native Qualcomm Bluetooth-кодом. В строках/символах обнаружены A2DP JNI-операции, `setCodecConfigPreferenceNative`, `getCodecSpecific1/2/3/4`, `prepareCodecPreferences` и связь с `A2dpNativeInterface`. | Передаёт запрос codec config вниз. Runtime-тест подтверждает, что `0x8007` доходит до `A2dpNativeInterface.setCodecConfigPreference`; JNI wrapper возвращает `true`. Это доказывает успешный вызов JNI-метода, но не применение 900 кбит/с в encoder и не подтверждение peer. |
| `qti_audio_2_1.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so` | Сгенерированная HIDL proxy/stub библиотека для `vendor.qti.hardware.bluetooth_audio@2.1`, включая интерфейсы Bluetooth Audio Provider. | Interface/transport layer. В исследованном ELF нет оснований считать её местом расчёта целевого LHDC V5 bitrate. |
| `qti_audio_2_0.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.0.so` | Более старая сгенерированная HIDL proxy/stub реализация интерфейсов Bluetooth Audio Provider / Factory. | Совместимость и доставка вызовов интерфейса; не основной алгоритм выбора качества LHDC V5. |
| `qualcomm_audio_1_0.so` | `/system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so` | Legacy HIDL interface wrappers для `com.qualcomm.qti.bluetooth_audio@1.0`. | Legacy interface/transport слой. Нет подтверждений, что именно здесь назначается bitrate активного LHDC V5 encoder. |

### Граница ответственности HAL и interface libraries

`bluetooth_impl_qti.so` работает на уровне HCI-транспорта. Три HIDL-библиотеки — интерфейсные proxy/stub реализации. `libbluetooth_qti_jni.so` получает и передаёт запрос, но runtime-лог уже показывает, что `0x8007` доходит до JNI, а после этого активное событие всё равно содержит `0x8003`.

По имеющимся runtime-данным эти библиотеки обеспечивают HCI transport, интерфейс аудиопровайдера и Java/native handoff. Запрос `0x8007` доходит до JNI boundary, тогда как активная конфигурация остаётся `0x8003`; сам механизм изменения target bitrate находится ниже этого интерфейсного слоя.

## QTI A2DP codec adapter: `libbluetooth_qti.so`

**ARM64:** `/system_ext/lib64/libbluetooth_qti.so`  
**ARM32:** `/system_ext/lib/libbluetooth_qti.so`

Эта библиотека принципиально отличается от пяти interface/HAL-файлов: в ней находится Qualcomm Bluetooth A2DP/codec integration. В исследованном бинарнике найдены строки/имена функций, связанные с:

- `A2DP_VendorAdjustCodecLhdcV5`;
- `A2dpLhdcToHalConfig`;
- `A2DP_ParseInfoLhdcV5`;
- `A2DP_VendorGetMaxBitRateLhdcV5` / `A2DP_VendorGetMinBitRateLhdcV5`;
- `lhdcv5BT_set_bitrate`, `lhdcv5BT_set_max_bitrate`, `lhdcv5BT_set_min_bitrate`, `lhdcv5BT_get_bitrate`, `lhdcv5BT_adjust_bitrate`;
- `QUALITY_LOW`, `QUALITY_MID`, `QUALITY_HIGH`, `QUALITY_ABR`, `HIGH_QUALITY`;
- лимитами `MaxTargetBitrate_400k`, `MaxTargetBitrate_500k`, `MaxTargetBitrate_900k` и дополнительными V4/V5 compatibility caps.

Поэтому `libbluetooth_qti.so` — центральная точка для исследования того, как Android codec config преобразуется в vendor LHDC V5 quality mode и параметры encoder.

### Whitelist patch и runtime evidence

Активный ARM64 path в process maps: `/system_ext/lib64/libbluetooth_qti.so`. SHA-256 активного patched файла:

`6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`

Это точный результат whitelist-патча основного Magisk-модуля. В известном ARM64 бинарнике он меняет 4 байта по file offset `0x48E228`; ARM32 Thumb-вариант меняет 6 байт по `0x2EB9C2`. Установщик не выбирает произвольный готовый ELF: он ищет on-device библиотеку с одним из известных полных SHA-256, копирует её в systemless overlay, применяет фиксированный патч только к известному stock SHA и сверяет итоговый SHA. Неизвестный бинарник отклоняется. Это SHA-guarded fixed-offset patching, а не поиск кода по сигнатурам/сканирование инструкций.

Приватный исследовательский репозиторий содержит обе ARM64 comparison copies: stock `libbluetooth_qti.so` и `qti64_patched.so`. Их побайтное сравнение подтвердило, что:

- оба файла имеют размер 6,980,240 bytes;
- различаются только 4 байта в `0x48E228–0x48E22B`;
- все восемь инструкций в zero-limit normalization range совпадают побайтно.

Следовательно, whitelist-патч не сдвинул функции и не изменил инструкции в диапазоне zero-limit correction. Но runtime-проверка zero-limit patch пока выполнялась только на уже whitelist-patched библиотеке; stock runtime-вариант не тестировался.

При этом в диагностическом logcat около `22:04:16` повторяется сообщение:

`is_support_lhdc5: can not support lhdc 5.0`

Нельзя автоматически считать его доказательством отказа того же predicate, который изменён известным whitelist-патчем. Необходимо локализовать call site этой строки и проверить, является ли это отдельной проверкой возможностей/параметров codec parser. Наличие сообщения при совпадающем patched SHA — отдельное расхождение, требующее исследования.

## Реальные LHDC encoder-библиотеки, найденные в `com.android.bluetooth`

В process maps сохранены два снимка `/proc/<PID>/maps` процесса `com.android.bluetooth`:

- `22:04:09`, PID `25659`: отображаются `libbluetooth_qti.so`, JNI и Bluetooth Audio interface libraries; четыре отдельные LHDC-библиотеки ещё не видны.
- `22:04:11`, тот же PID: появились все четыре файла ниже.

Это подтверждает динамическую загрузку LHDC-библиотек во время Bluetooth session/инициализации кодека. Их отсутствие в раннем снимке процесса не означает, что их нет в прошивке.

| Библиотека | Путь на устройстве | Размер | SHA-256 из `device.txt` | Роль / зависимость |
|---|---|---:|---|---|
| `liblhdcv5BT_enc.so` | `/system/lib64/liblhdcv5BT_enc.so` | 23,224 B | `e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab` | LHDC V5 BT encoder API; зависит от `liblhdcv5.so`; экспортирует bitrate-control и encoder-handle functions. |
| `liblhdcv5.so` | `/system/lib64/liblhdcv5.so` | 3,542,520 B | `63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606` | Основной LHDC V5 codec/backend; содержит codec processing/AR API. |
| `liblhdcBT_enc.so` | `/system/lib64/liblhdcBT_enc.so` | 23,264 B | `228e9f7393d528917dcdc2d49f7a4ec39571ad53ff486dcfdee78c3b33520692` | Bluetooth encoder API более раннего LHDC; зависит от `liblhdc.so`. Это не V5 API. |
| `liblhdc.so` | `/system/lib64/liblhdc.so` | 4,001,592 B | `3cdc73f296a56864e245dfca8385d2d4f9a21793d05336c754779802b984573a` | Основной backend более раннего LHDC; зависимость legacy `liblhdcBT_enc.so`. Не путать с `liblhdcv5.so`. |

Все четыре encoder-библиотеки проверены как ELF64 AArch64. Их SHA-256 совпадают с хэшами соответствующих runtime-файлов, записанными в диагностических метаданных.

### Экспортируемые функции `liblhdcv5BT_enc.so`

В `.dynsym` этого бинарника экспортируются следующие функции. Значения — ELF `st_value` (виртуальные адреса относительно образа ELF), **не** файловые offsets и **не** готовые runtime-адреса процесса.

| Символ | ELF `st_value` | Назначение по имени API |
|---|---:|---|
| `lhdcv5BT_get_handle` | `0x30a8` | Получить encoder handle |
| `lhdcv5BT_free_handle` | `0x3020` | Освободить handle |
| `lhdcv5BT_get_bitrate` | `0x320c` | Прочитать текущий bitrate |
| `lhdcv5BT_set_bitrate` | `0x32f4` | Установить target bitrate/quality index |
| `lhdcv5BT_set_max_bitrate` | `0x349c` | Установить maximum bitrate limit |
| `lhdcv5BT_set_min_bitrate` | `0x35f8` | Установить minimum bitrate limit |
| `lhdcv5BT_adjust_bitrate` | `0x36dc` | Выполнить adaptive bitrate adjustment |
| `lhdcv5BT_init_encoder` | `0x3cf0` | Инициализировать encoder |
| `lhdcv5BT_encode` | `0x3f34` | Кодировать аудиоданные |

Это наиболее конкретная найденная native-stage точка: API реально экспортируется, target/max/min/adjust/get — отдельные операции, библиотека загружена в Bluetooth process.

Наличие export не означает, что setter безопасно вызывать из произвольного контекста. Сначала требуется установить точную сигнатуру, порядок параметров, допустимый enum и срок жизни действительного encoder handle. Не использовать guessed pointer или fabricated handle.

### Legacy encoder API

`liblhdcBT_enc.so` отдельно экспортирует `lhdcBT_set_bitrate`, `lhdcBT_set_max_bitrate`, `lhdcBT_adjust_bitrate`, `lhdcBT_get_bitrate`, `lhdcBT_init_encoder` и handle operations. Это legacy LHDC API. Для текущей задачи V5 сначала отслеживать `lhdcv5BT_*`; legacy-вызовы рассматривать как fallback/compatibility только при подтверждении активного использования.

## Что показывают runtime-логи о цепочке запроса

LSPosed runtime records показывают:

1. Выбор строки 900 кбит/с проходит через исправленный Settings mapping: `0x8003` (значение, переданное OEM Settings для четвёртой строки) преобразуется в `0x8007`.
2. `createCodecConfig()` и `BluetoothA2dp.setCodecConfigPreference()` получают `0x8007`.
3. В Bluetooth process `A2dpService`, `A2dpCodecConfig` и `A2dpNativeInterface` видят запрос с `codecSpecific1=0x8007`.
4. `A2dpNativeInterface.setCodecConfigPreference` возвращает `true`, а `A2dpCodecConfig` сообщает `isSelectable=true`.
5. Следующий `A2dpStateMachine.processCodecConfigEvent` всё равно получает/сохраняет активный `codecSpecific1=0x8003`.

Итак, Java mapping исправлен и запрос доходит до native interface, но активная codec configuration не переходит на `0x8007`. Возврат `true` от JNI/API не доказывает, что encoder изменил bitrate.

## QTI zero-limit normalization: подтверждённая native-логика

Read-only Frida traces локализовали причину clamp в ARM64 `libbluetooth_qti.so`:

- `lhdc_qti_config_trace.js` зафиксировал вход codec parser и чтение peer bitrate fields;
- `lhdc_qti_source_trace.js` отделил сохранённую config от peer-derived P7;
- `lhdc_qti_user_config_trace.js`, `lhdc_qti_setter_trace.js` и `lhdc_qti_lifecycle_trace.js` показали путь user config, active object, vtable и структуру config object;
- `lhdc_qti_mutation_trace.js` локализовал копирование/изменение user и active config;
- `lhdc_qti_normalize_trace.js` показал оба clamp branch и запись неправильного значения в saved user config.

В активном объекте `object+0xc8` содержит active codecSpecific1, `object+0x1c8` — saved user value, `object+0x208` — secondary config. На входе normalizer saved user value был `0x8007`, active value — `0x8003`, а `x24=11` (quality index 7 со внутренним смещением +4). При P7 max=0 старый lookup вернул `x25=7`; сравнение `11 > 7` привело к записи `0x8003` по VA `0x490944`. После min lookup saved config копировалась в active config.

Нули P7 означают отсутствие предела, а не фиксированный bitrate. Для внутренней шкалы index+4 корректные таблицы таковы:

| P7 max field | Threshold | Смысл |
|---:|---:|---|
| 0x00 | 12 | no upper cap / 1000 |
| 0x10 | 9 | max 400 |
| 0x20 | 10 | max 500 |
| 0x30 | 11 | max 900 |

| P7 min field | Threshold | Смысл для этого firmware |
|---:|---:|---|
| 0x00 | 4 | no lower floor / 64 |
| 0x40 | 5 | min 128 |
| 0x80 | 7 | min 256 |
| 0xC0 | 9 | min 400 |

### Восемь ARM64 instruction replacements

Все значения ниже относятся к точному QTI ELF SHA-256 `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`. Для этого ELF PT_LOAD segment, покрывающий диапазон, имеет совпадающие p_offset и p_vaddr, поэтому указанный VA совпадает с file offset. Это частное свойство данного ELF, не общее правило для всех библиотек.

| ELF VA / file offset | Старые байты | Новые байты | Назначение |
|---:|---|---|---|
| 0x4908f8 | `e9 a0 80 52` | `89 21 81 52` | max table low half |
| 0x4908fc | `c9 e0 a0 72` | `49 61 a1 72` | max table high half |
| 0x49090c | `19 09 00 12` | `19 0d 00 12` | max lookup mask: 7 → 15 |
| 0x490918 | `08 09 40 92` | `08 0d 40 92` | max clamp mask: 7 → 15 |
| 0x490954 | `09 20 80 52` | `89 a0 80 52` | min table low half |
| 0x490958 | `69 a0 a0 72` | `e9 20 a1 72` | min table high half |
| 0x490968 | `19 09 00 12` | `19 0d 00 12` | min lookup mask: 7 → 15 |
| 0x490974 | `08 09 40 92` | `08 0d 40 92` | min clamp mask: 7 → 15 |

### Runtime evidence and patch candidates

`lhdc_qti_zero_limit_runtime_test.js` проверил все восемь исходных instruction words, изменил загруженный image через Frida `Memory.patchCode` и проверил все восемь новых последовательностей. Затем encoder hooks зафиксировали `set_max_bitrate(index=7)`, `set_min_bitrate(index=0)`, `set_bitrate(index=7)`; все вызовы завершились status 0. Отдельный dumpsys показал активный `codecSpecific1=0x8007`, `HIGH_900`, `900000` и playback active.

Offline SHA-256 после применения тех же восьми replacements:

- stock SHA `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734` → `152e6f8365e6d5d64a67e510a677f187385340a46af2ba988f67bf8143a2779b`;
- whitelist-patched SHA `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14` → `6bdf15cd260af4485c036e043ac89e1347373fd7882b1ff0e91e2392bc5a5727`.

Оба файла — только расчётные offline candidates; постоянная установка или runtime-тест кандидата stock+zero-limit patch не выполнялись. ARM32-вариант этого zero-limit patch не разработан и не проверен. Не публиковать proprietary ELF файлы.

## Ограничения интерпретации и статус

- Активный runtime test был выполнен на уже whitelist-patched ARM64 QTI library. Сравнение stock/patched ELF показывает одинаковые bytes во всех восьми patch sites, но не заменяет тест на stock runtime.
- Frida in-memory patch не изменяет библиотеку на диске и теряется после перезапуска Bluetooth process или reboot.
- Текущий LSPosed APK содержит Java mapping и диагностические hooks, но не содержит native/JNI helper для eight-instruction patch.
- Для переноса в LSPosed потребуется native helper в процессе `com.android.bluetooth`, точное событие после загрузки QTI library и до первого вызова normalizer, hash/build/byte guards, безопасное изменение page permissions, cache flush, verification и clean refusal on any mismatch.
- Runtime QTI state и Android active codec config подтверждают HIGH_900 / 900000 после теста. Независимое измерение post-patch HCI/RTP media-stream throughput и режим 1 Mbps ещё не выполнены.
- `isSelectable=true` и JNI return `true` сами по себе не подтверждают bitrate.
- ELF VA, file offset и runtime process address различаются; runtime address зависит от load bias/ASLR.
- Не менять backend `g_bitrate_table_48k`: таблица уже содержит 900 и 1000.

См. [native bitrate investigation](NATIVE_BITRATE_INVESTIGATION.ru.md), [Frida tools README](../tools/README.ru.md) и [log findings](LOG_FINDINGS.ru.md).


## Ограничения интерпретации

- `isSelectable=true` отражает пригодность конфигурации по Android capability check, но не подтверждает применение конкретного encoder bitrate.
- Возврат `true` от JNI/API не подтверждает, что активная конфигурация или текущая скорость кодирования изменились.
- `codecSpecific1` — поле codec configuration; его следует сверять с encoder status и медиапотоком, а не трактовать как самостоятельное измерение битрейта.
- ELF `st_value` — виртуальный адрес символа в образе ELF. Он не является файловым offset или абсолютным адресом процесса; runtime address зависит от load bias и ASLR.
- Дамп HCI/AudioFlinger и имя режима не заменяют измерение encoder bitrate.
## Связанные материалы

- [Выводы по логам](LOG_FINDINGS.ru.md)
- [Отчёт Settings/Smali/ARSC и mapping](RESEARCH.ru.md)
- [Runtime-диагностика LSPosed](LSPOSED_RUNTIME_DIAGNOSTICS.ru.md)
- Основные Magisk и LSPosed исходники: [Magisk-Module-Fixing-LHDC-on-Xiaomi](https://github.com/ENEIZEM/Magisk-Module-Fixing-LHDC-on-Xiaomi)

## Дополнительные результаты статического анализа QTI ELF (build-specific, предварительные)

Исследованный ARM64 QTI ELF с device SHA-256 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 содержит строки encoder API и использует динамическое разрешение V5 функций через dlopen/dlsym. Поэтому отсутствие обычной статической PLT relocation для lhdcv5BT_* не означает, что QTI не вызывает encoder; PLT-only наблюдение этих символов может пропустить вызовы.

Предварительная ручная разметка ARM64 кода выявила следующие кандидаты в таблице function pointers QTI (смещения относительно базы соответствующей таблицы, не файловые offsets):

| Offset | Предполагаемый API |
|---:|---|
| +0x2D0 | lhdcv5BT_get_bitrate |
| +0x2D8 | lhdcv5BT_set_bitrate |
| +0x2E0 | lhdcv5BT_set_max_bitrate |
| +0x2E8 | lhdcv5BT_set_min_bitrate |
| +0x300 | lhdcv5BT_init_encoder |

В исследованной последовательности настройки encoder выглядят как передача target при init, затем установка max/min и повторная установка target. Также отмечены кандидаты на offsets полей конфигурации +0x1C (target), +0x24 (max) и +0x28 (min). В отдельной глобальной структуре предварительно выделены кандидаты +0x274 (target), +0x27C и +0x280 (другие bitrate indices), +0x258 (encoder state). Call site getter находится в районе ELF VA 0x493620–0x493760 и связан с диагностическим format string “LHDC transmission bitrate (Kbps) : %d”.

**Все перечисленные offsets — предварительные результаты ручного статического disassembly конкретного ELF, а не подтверждённые ABI/source declarations и не runtime hook results.** Они зависят от точного QTI build, не должны применяться как patch offsets и требуют повторной проверки по SHA-256, function boundaries, data-flow и runtime call arguments. ELF VA, file offset и runtime address — разные величины; runtime address также зависит от load bias/ASLR.

Для воспроизведения section/symbol/string/relocation анализа используется [tools/inspect_elf.py](../tools/inspect_elf.py); инструкции AArch64 исследуются внешним llvm-objdump. Эти инструменты не изменяют бинарники.

## Таблица bitrate в backend ELF (48 kHz)

В точном backend ELF /system/lib64/liblhdcv5.so (device SHA-256 63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606) статически извлечён символ g_bitrate_table_48k. Его uint32 значения по zero-based index:

| Index | Табличное значение |
|---:|---:|
| 0 | 64 |
| 1 | 128 |
| 2 | 192 |
| 3 | 256 |
| 4 | 320 |
| 5 | 400 |
| 6 | 500 |
| 7 | 900 |
| 8 | 1000 |
| 9 | 2000 |

Это внутренняя lookup table backend для 48 kHz, а не самостоятельное измерение потока. Значения 256 и 320 согласуются с отдельными runtime dumps LOW_256 / LOW_320. Таблица не доказывает, что все quality enums во всех encoder builds используют те же индексы.

Извлечение массива теперь можно воспроизвести инструментом [tools/extract_elf_tables.py](../tools/extract_elf_tables.py). Проверяйте SHA-256 входного ELF: не переносите таблицу на другую версию библиотеки.
