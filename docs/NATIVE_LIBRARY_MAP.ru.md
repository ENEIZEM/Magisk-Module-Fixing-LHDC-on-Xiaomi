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
  -> libbluetooth_qti.so (Qualcomm A2DP / LHDC codec integration)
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

Активный ARM64 path в process maps: `/system_ext/lib64/libbluetooth_qti.so`. В В диагностических метаданных записан SHA-256:

`6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`

Это хэш пропатченной ARM64-библиотеки, ожидаемый основным Magisk whitelist-fix. Диагностический снимок, таким образом, зафиксировал пропатченную библиотеку.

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

## Неустановленные участки native-конфигурации

В исследованных библиотеках обнаружены QTI-функции `A2DP_VendorAdjustCodecLhdcV5` и `A2dpLhdcToHalConfig`, а также отдельные encoder API для задания текущей цели, максимума, минимума и ABR-коррекции. Runtime-логи показывают, что для режима 900 кбит/с QTI выставляет максимум `LHDCV5_QUALITY_HIGH`, а текущую цель — `LHDCV5_QUALITY_LOW3`. Следующее активное событие Android Bluetooth содержит `codecSpecific1=0x8003`.

Пока не прослежены:
- преобразование входящего `codecSpecific1` и vendor quality mode в аргументы `lhdcv5BT_set_bitrate` и `lhdcv5BT_set_max_bitrate`;
- соответствие внутренних enum `LOW3`, `LOW4` и `HIGH` конкретному битрейту текущей версии encoder;
- источник активного callback с `0x8003` после отправки `0x8007`;
- порядок и условия вызовов encoder `set` / `adjust` / `get` при обычном и ABR режимах.

Наличие имен функций и экспортов подтверждает существование API, но не раскрывает сигнатуры, аргументы, handle lifecycle и ветвление caller-side кода. Java hooks подтверждают только путь до JNI/native interface; они не устанавливают внутренний native call graph.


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
