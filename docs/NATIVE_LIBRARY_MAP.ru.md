**Языки**: [English](NATIVE_LIBRARY_MAP.md) | [Русский](NATIVE_LIBRARY_MAP.ru.md)

# Карта Bluetooth-библиотек и нативного пути LHDC V5

## Среда исследования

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

## Пять изученных библиотек из `lhdc-bins/`

Все пять файлов — ELF64 AArch64. Исследованные копии находятся в приватном репозитории `ENEIZEM/lhdc/lhdc-bins/`.

| Файл в репозитории | Фактический путь на устройстве | Роль | Влияние на битрейт |
|---|---|---|---|
| `bluetooth_impl_qti.so` | `/vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so` | Qualcomm HCI HAL implementation: HCI UART transport, controller firmware download, transport/power/QMI и связь с Bluetooth-контроллером. Работает в отдельном процессе `android.hardware.bluetooth@1.0-service-qti`. | Не выбирает `LOW_256`, `HIGH` или фиксированный bitrate LHDC. Может влиять на устойчивость/пропускную способность Bluetooth-транспорта в целом, но это не целевая точка для исправления codec quality mapping. |
| `libbluetooth_qti_jni.so` | `/system/lib64/libbluetooth_qti_jni.so` | JNI-мост между Java Bluetooth service и native Qualcomm Bluetooth-кодом. В строках/символах обнаружены A2DP JNI-операции, `setCodecConfigPreferenceNative`, `getCodecSpecific1/2/3/4`, `prepareCodecPreferences` и связь с `A2dpNativeInterface`. | Передаёт запрос codec config вниз. Runtime-тест подтверждает, что `0x8007` доходит до `A2dpNativeInterface.setCodecConfigPreference`; JNI wrapper возвращает `true`. Это доказывает успешный вызов JNI-метода, но не применение 900 кбит/с в encoder и не подтверждение peer. |
| `qti_audio_2_1.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so` | Сгенерированная HIDL proxy/stub библиотека для `vendor.qti.hardware.bluetooth_audio@2.1`, включая интерфейсы Bluetooth Audio Provider. | Interface/transport layer. В исследованном ELF нет оснований считать её местом расчёта целевого LHDC V5 bitrate. |
| `qti_audio_2_0.so` | `/system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.0.so` | Более старая сгенерированная HIDL proxy/stub реализация интерфейсов Bluetooth Audio Provider / Factory. | Совместимость и доставка вызовов интерфейса; не основной алгоритм выбора качества LHDC V5. |
| `qualcomm_audio_1_0.so` | `/system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so` | Legacy HIDL interface wrappers для `com.qualcomm.qti.bluetooth_audio@1.0`. | Legacy interface/transport слой. Нет подтверждений, что именно здесь назначается bitrate активного LHDC V5 encoder. |

### Почему эти пять файлов не следует патчить ради 900 кбит/с

`bluetooth_impl_qti.so` работает на уровне HCI-транспорта. Три HIDL-библиотеки — интерфейсные proxy/stub реализации. `libbluetooth_qti_jni.so` получает и передаёт запрос, но runtime-лог уже показывает, что `0x8007` доходит до JNI, а после этого активное событие всё равно содержит `0x8003`.

Следовательно, повторное изменение HCI HAL, HIDL wrappers или уже пройденного Java/JNI участка не объясняет возврат к `0x8003`. Следующий анализ должен находиться ниже JNI: в Qualcomm A2DP codec adapter и encoder API.

## Главная Qualcomm A2DP-библиотека: `libbluetooth_qti.so`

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

### Уже установленный whitelist-патч

Активный ARM64 path в диагностическом снимке: `/system_ext/lib64/libbluetooth_qti.so`. В `lhdc-v5-diag/device.txt` записан SHA-256:

`6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`

Это хэш пропатченной ARM64-библиотеки, ожидаемый основным Magisk whitelist-fix. Диагностический снимок, таким образом, зафиксировал пропатченную библиотеку.

При этом в `lhdc-v5-diag/logcat.txt` около `22:04:16` повторяется сообщение:

`is_support_lhdc5: can not support lhdc 5.0`

Нельзя автоматически считать его доказательством отказа того же predicate, который изменён известным whitelist-патчем. Необходимо локализовать call site этой строки и проверить, является ли это отдельной проверкой возможностей/параметров codec parser. Наличие сообщения при совпадающем patched SHA — отдельное расхождение, требующее исследования.

## Реальные LHDC encoder-библиотеки, найденные в `com.android.bluetooth`

В `lhdc-v5-diag/maps.log` сохранены два снимка `/proc/<PID>/maps` процесса `com.android.bluetooth`:

- `22:04:09`, PID `25659`: отображаются `libbluetooth_qti.so`, JNI и Bluetooth Audio interface libraries; четыре отдельные LHDC-библиотеки ещё не видны.
- `22:04:11`, тот же PID: появились все четыре файла ниже.

Это подтверждает динамическую загрузку LHDC-библиотек во время Bluetooth session/инициализации кодека. Их отсутствие в раннем снимке процесса не означает, что их нет в прошивке.

| Библиотека | Путь на устройстве | Размер | SHA-256 из `device.txt` | Роль / зависимость |
|---|---|---:|---|---|
| `liblhdcv5BT_enc.so` | `/system/lib64/liblhdcv5BT_enc.so` | 23,224 B | `e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab` | LHDC V5 BT encoder API; зависит от `liblhdcv5.so`; экспортирует bitrate-control и encoder-handle functions. |
| `liblhdcv5.so` | `/system/lib64/liblhdcv5.so` | 3,542,520 B | `63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606` | Основной LHDC V5 codec/backend; содержит codec processing/AR API. |
| `liblhdcBT_enc.so` | `/system/lib64/liblhdcBT_enc.so` | 23,264 B | `228e9f7393d528917dcdc2d49f7a4ec39571ad53ff486dcfdee78c3b33520692` | Bluetooth encoder API более раннего LHDC; зависит от `liblhdc.so`. Это не V5 API. |
| `liblhdc.so` | `/system/lib64/liblhdc.so` | 4,001,592 B | `3cdc73f296a56864e245dfca8385d2d4f9a21793d05336c754779802b984573a` | Основной backend более раннего LHDC; зависимость legacy `liblhdcBT_enc.so`. Не путать с `liblhdcv5.so`. |

Все четыре файла из `lhdc-analysis/` проверены как ELF64 AArch64. SHA-256, вычисленные по бинарникам в исследовательском репозитории, совпали с хэшами из `lhdc-v5-diag/device.txt`.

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

LSPosed diagnostic records от 23.12.2026 показывают:

1. Выбор строки 900 кбит/с проходит через исправленный Settings mapping: `0x8003` (значение, переданное OEM Settings для четвёртой строки) преобразуется в `0x8007`.
2. `createCodecConfig()` и `BluetoothA2dp.setCodecConfigPreference()` получают `0x8007`.
3. В Bluetooth process `A2dpService`, `A2dpCodecConfig` и `A2dpNativeInterface` видят запрос с `codecSpecific1=0x8007`.
4. `A2dpNativeInterface.setCodecConfigPreference` возвращает `true`, а `A2dpCodecConfig` сообщает `isSelectable=true`.
5. Следующий `A2dpStateMachine.processCodecConfigEvent` всё равно получает/сохраняет активный `codecSpecific1=0x8003`.

Итак, Java mapping исправлен и запрос доходит до native interface, но активная codec configuration не переходит на `0x8007`. Возврат `true` от JNI/API не доказывает, что encoder изменил bitrate.

## Самое перспективное направление исправления

Приоритет следующего этапа:

1. Изучить relocation/import tables `libbluetooth_qti.so` и определить, где вызываются `lhdcv5BT_set_bitrate`, `lhdcv5BT_set_max_bitrate`, `lhdcv5BT_set_min_bitrate`, `lhdcv5BT_adjust_bitrate` и `lhdcv5BT_get_bitrate`.
2. Сопоставить вызовы с `A2DP_VendorAdjustCodecLhdcV5` и `A2dpLhdcToHalConfig`: какие входные `codecSpecific1`, quality mode, min/max limits и значения передаются в encoder.
3. При native instrumentation записать аргументы, return values, handle и последовательность вызовов вокруг выбора 900 кбит/с. Сравнить с режимом 256 кбит/с.
4. Отдельно разобрать ABR. В более ранних logcat-снимках были `final quality mode(0x08) = ABR`, `lhdcv5BT_set_max_bitrate: Update Max target bitrate(HIGH)` и `lhdcv5BT_set_bitrate: Update target bitrate(LOW4)`. Это подтверждает, что max cap и текущий target — разные параметры. Точное соответствие `LOW4` фиксированному числу кбит/с в этой сборке пока не установлено.
5. Только после определения сигнатур, enum и корректного encoder handle решать, нужен ли native hook или systemless binary patch. Java-only LSPosed hook не перехватывает произвольные C/C++ API-вызовы.

`libbluetooth_qti.so` — основной кандидат для изучения логики преобразования; `liblhdcv5BT_enc.so` — наиболее перспективная подтверждённая точка наблюдения/управления реальным V5 encoder API; `liblhdcv5.so` — связанный backend. HCI HAL и HIDL wrapper libraries не являются приоритетными целями.

## Что не делать

- Не считать Settings selection, `isSelectable=true` или JNI `result=true` доказательством активного битрейта.
- Не подменять только UI/dumpsys callback значением 900: это не изменит поток.
- Не менять `codecSpecific2/3/4`, codec priority или случайные поля config.
- Не выключать и не принуждать Bluetooth offload через свойства: предыдущая проба `persist.bluetooth.a2dp_offload.disabled=true` нарушала маршрутизацию и не исправляла bitrate.
- Не использовать ELF `st_value` как файловый offset. Учитывать ABI, build hash, relocation и ASLR.
- Не распространять proprietary Qualcomm binaries публично; для документации достаточно путей, хэшей, размеров и результатов анализа.

## Связанные материалы

- [Выводы по логам](LOG_FINDINGS.ru.md)
- [Отчёт Settings/Smali/ARSC и mapping](RESEARCH.ru.md)
- [Runtime-диагностика LSPosed](LSPOSED_RUNTIME_DIAGNOSTICS.ru.md)
- Исследовательские бинарники и диагностические снимки: [ENEIZEM/lhdc](https://github.com/ENEIZEM/lhdc)
- Основные Magisk и LSPosed исходники: [Magisk-Module-Fixing-LHDC-on-Xiaomi](https://github.com/ENEIZEM/Magisk-Module-Fixing-LHDC-on-Xiaomi)
