**Языки**: [English summary](NATIVE_BITRATE_INVESTIGATION.md) | [Русский отчёт](NATIVE_BITRATE_INVESTIGATION.ru.md)

# Исследование native-цепочки LHDC V5 и фактического битрейта

## 1. Область и проверенная конфигурация

Цель исследования — добиться корректного применения выбранного качества LHDC V5, не подменяя отображаемое состояние и не маскируя фактический битрейт.

- Устройство: Xiaomi Redmi Note 12 Pro 4G, модель **2209116AG**, codename **sweet**.
- SoC: Qualcomm SM7150; board platform: **sm6150**.
- ОС: Android 13 / SDK 33; HyperOS **V816.0.34.0.THGMIXM**.
- Bluetooth-путь: A2DP, LHDC V5, программное кодирование.
- Наушники: поддержка LHDC V5 и заявленная поддержка битрейта до 1 Мбит/с в этом кодеке.

Результаты нельзя переносить на другую модель или сборку без повторной проверки хэшей и runtime-путей. Документ описывает диагностические факты, а не утверждает, что 900 кбит/с или 1 Мбит/с уже работают.

## 2. Подтверждённое состояние

**Java mapping исправлен и runtime-проверен:** выбор строки 900 кбит/с преобразуется в `codecSpecific1=0x8007`; значение проходит через BluetoothA2dp, A2dpService, A2dpCodecConfig и A2dpNativeInterface. Возврат `true` из JNI подтверждает приём вызова обёрткой, но сам по себе не подтверждает применение битрейта.

**Причина native-нормализации локализована:** QTI сравнивал внутренний quality index со значениями max/min lookup tables без учёта внутреннего смещения `+4`. Для peer capabilities с нулевыми P7 min/max fields это приводило к clamp запроса 900 кбит/с до индекса 3. Исправленная таблица была проверена временным Frida in-memory patch на активной ARM64 `libbluetooth_qti.so`.

**Результат runtime-теста:** после патча QTI вызвал encoder setters с `max=7`, `min=0`, `target=7`; все три вызова вернули status 0. Отдельный `dumpsys bluetooth_manager` сообщил активный `codecSpecific1=0x8007`, `HIGH_900` и `900000`.

**Границы подтверждения:** Frida изменила только память процесса Bluetooth; постоянная библиотека и текущий LSPosed APK не менялись. QTI-reported state и активная Bluetooth-конфигурация согласованы, но независимое измерение фактической скорости нового медиапотока ещё не выполнено. Режим 1 Мбит/с не проверялся.

## 3. Как исследовался Settings.apk

Проверялся системный файл:

- Путь: **/system_ext/priv-app/Settings/Settings.apk**.
- SHA-256: **74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1**.
- Изучаемый DEX: **classes2.dex**.

### 3.1. DEX и Smali

В MT Manager APK был открыт через **DEX Editor+**. В `classes2.dex` изучены следующие Smali-классы:

- **BluetoothLHDCAudioQualityPreferenceController**;
- **BluetoothA2dpConfigStore**.

В `BluetoothLHDCAudioQualityPreferenceController` метод `displayPreference(PreferenceScreen)` программно формирует пять видимых пунктов из отдельных `R$string` ресурсов. Для форматирования передаются значения `0x100` (256), `0x190` (400), `0x1f4` и `0x230` (500/560), `0x384` (900), а пятый пункт — Best effort / Auto. Метод `writeConfigurationValues(Object)` получает выбранное значение, вызывает `findIndexOfValue()`, использует **позицию строки** (0–4) и добавляет `0x8000`. Числовое содержимое `entryValues` не становится индексом качества автоматически.

Фактическое штатное преобразование:

| Позиция строки | Значение, которое штатный Settings отправлял в codecSpecific1 | Желаемый индекс LHDC V5 | Исправленное codecSpecific1 |
|---:|---:|---:|---:|
| 0 — 256 кбит/с | 0x8000 | 3 | 0x8003 |
| 1 — 400 кбит/с | 0x8001 | 5 | 0x8005 |
| 2 — 500/560 кбит/с | 0x8002 | 6 | 0x8006 |
| 3 — 900 кбит/с | 0x8003 | 7 | 0x8007 |
| 4 — Auto | 0x8004 | 9 | 0x8009 |

Таким образом, штатная строка 900 кбит/с ошибочно превращалась в 0x8003, то есть в режим LOW_256 на проверенной конфигурации.

### 3.2. ConfigStore

В `BluetoothA2dpConfigStore` метод `setLhdcSpecificValue(int)` просто преобразует `int` в `long` и сохраняет его в `mLhdcSpecificValue`. Затем `createCodecConfig()` для LHDC codec types копирует это поле в `mCodecSpecific1Value` и передаёт его в `BluetoothCodecConfig.Builder.setCodecSpecific1()`. В этом участке отсутствует исправление позиции строки в vendor quality index.

Вывод: ConfigStore — транспорт/хранилище значения. Он не выполняет ошибочное преобразование и не является правильным местом для исправления.

### 3.3. resources.arsc

Таблица ресурсов `resources.arsc` открывалась в MT Manager через обычный **ARSC Editor** (не ARSC Editor+). Arsc Editor+ для этого файла выдавал сообщение “No a dex or arsc project”.

Найденные массивы:

| ID ресурса | Имя | Значения / назначение |
|---|---|---|
| 0x7f030065 | bluetooth_a2dp_codec_lhdc_playback_quality_values | 32768, 32769, 32770, 32771, 32772 (0x8000–0x8004) |
| 0x7f030064 | bluetooth_a2dp_codec_lhdc_playback_quality_titles | ресурсный список названий: 256, 320, 500/560, 900 кбит/с, Best effort |
| 0x7f030063 | bluetooth_a2dp_codec_lhdc_playback_quality_summaries | latency-optimized; connection quality; balanced; audio quality; Best effort / Auto |

Есть важная особенность: фактический контроллер Smali создаёт display labels через отдельные вызовы R$string. Поэтому ресурсный массив titles нельзя автоматически считать текстом, который виден в меню. В просмотренном Smali второй пункт создаётся с аргументом 0x190 (400). Для маппинга используется фактический порядок пяти строк, а не попытка отредактировать resources.arsc.

Изменение только массива entryValues не устраняет ошибку: Smali использует позицию из findIndexOfValue(). Патч Settings.apk не применялся: APK не редактировался, не переподписывался и не устанавливался.

### 3.4. Текущий LSPosed mapping

LSPosed-модуль преобразует значение при записи в ConfigStore и наблюдает Java-side цепочку. Проверенная прямая таблица — **[3, 5, 6, 7, 9]**; обратная таблица задумана как **3→0, 5→1, 6→2, 7→3, 9→4** (4 принят как совместимый старый вариант для второй строки).

Runtime-ограничение: хук чтения текущей строки в иерархии фактического контроллера не найден. Поэтому обратное отображение readback в UI пока не подтверждено. Статически приложенный Smali-класс `BluetoothLHDCAudioQualityPreferenceController` содержит `writeConfigurationValues(Object)`. Отдельно runtime LSPosed log для текущей прошивки фиксирует конкретный override `BluetoothQualityDialogPreferenceController.writeConfigurationValues(int)`; попытка перехвата abstract base method завершается ожидаемой ошибкой, так как abstract methods hook'ать нельзя. Не смешивать эти статические и runtime имена/сигнатуры.

## 4. Bluetooth-библиотеки: роли и расположение

Ниже перечислены системные Bluetooth-библиотеки и LHDC encoder-компоненты с их runtime-путями и назначением. SHA в таблицах репозитория — Git blob ID, если явно не указано «SHA-256 устройства». Blob ID не является SHA-256 файла.

### 4.1. QTI / Android Bluetooth stack и transport interfaces

| Файл в исследовательском репозитории | Runtime-путь на устройстве | Роль | Связь с обработкой битрейта |
|---|---|---|---|
| bluetooth_impl_qti.so | /vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so | Qualcomm HCI UART HAL: транспорт с контроллером, firmware patch download, QMI и инициализация Bluetooth controller. | Не содержит изучаемой логики LHDC quality/encoder. Не кандидат для исправления битрейта. |
| libbluetooth_qti_jni.so | /system/lib64/libbluetooth_qti_jni.so | JNI-мост Android Bluetooth Java ↔ native QTI. Есть строки и API-переходы setCodecConfigPreferenceNative, getCodecSpecific1/2/3/4 и A2DP callbacks. | Важен как последний проверенный Java/JNI handoff. LSPosed видит 0x8007 на входе и true на выходе wrapper, но active callback остаётся 0x8003. Нет доказательств, что JNI меняет encoder target. |
| qti_audio_2_1.so | /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so | Сгенерированные HIDL proxy/stub/interface wrappers для QTI Bluetooth Audio Provider. | Транспорт интерфейса, не реализация bitrate algorithm. Низкий приоритет. |
| qti_audio_2_0.so | /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.0.so | Более старая HIDL версия provider/port/factory wrappers. | Транспорт/совместимость, не сам LHDC V5 encoder. Низкий приоритет. |
| qualcomm_audio_1_0.so | /system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so | Legacy Qualcomm Bluetooth Audio interface wrappers. | Не найдена как точка управления целевым битрейтом. Низкий приоритет. |
| libbluetooth_qti.so (корень репозитория lhdc) | Offline stock copy; runtime path на устройстве: /system_ext/lib64/libbluetooth_qti.so | 64-битный исходный QTI Bluetooth stack без whitelist-патча. | Базовый образ для diff: отличается от qti64_patched.so только 4 байтами в точке whitelist-патча 0x48E228. |
| libbluetooth_qti2.so (корень репозитория lhdc) | Offline stock copy; 32-bit runtime path: /system_ext/lib/libbluetooth_qti.so | 32-битный исходный QTI Bluetooth stack без whitelist-патча. | Базовый образ для diff: отличается от qti32_patched.so только 6 байтами в точке whitelist-патча 0x2EB9C2. |
| qti64_patched.so | Offline patched copy; runtime path на устройстве: /system_ext/lib64/libbluetooth_qti.so | 64-битный QTI Bluetooth stack с применённым whitelist-патчем для sweet. | Содержит A2DP/LHDC V5 configuration, quality adjustment и вызовы V5 encoder API; это основной QTI caller-side компонент в исследуемой цепочке. |
| qti32_patched.so | Offline patched copy; 32-bit runtime path: /system_ext/lib/libbluetooth_qti.so | 32-битная версия QTI stack с тем же whitelist fix. | Для текущего 64-битного runtime-процесса вторична; нужна для совместимости ABI, если 32-bit путь реально используется. |
| bluetooth32.so, bluetooth64.so | Точные runtime-пути не установлены | Небольшие ELF stub/framework helper binaries. Имеют строки-зависимости Android Bluetooth audio/HCI interfaces; изученные таблицы не показали полезных LHDC bitrate exports. | Не приоритетны. Не следует приписывать им логику энкодера без дополнительной проверки. |

#### QTI A2DP codec adapter: `libbluetooth_qti.so`

В QTI бинарнике найдены строки/символические имена, относящиеся к:

- A2DP_VendorAdjustCodecLhdcV5;
- A2dpLhdcToHalConfig;
- lhdcv5BT_set_bitrate, lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate, lhdcv5BT_get_bitrate, lhdcv5BT_adjust_bitrate;
- MaxTargetBitrate_400k, MaxTargetBitrate_500k, MaxTargetBitrate_900k;
- сообщениям о downgrade/adjust quality mode на основе maxTargetBitrate.

Эти имена указывают на участок, где Android/QTI codec configuration переводится во внутреннюю конфигурацию HAL/encoder. Это наиболее перспективный caller-side участок, но одних строк из бинарника недостаточно, чтобы утверждать точное условие или смещение, ответственное за данный баг.

### 4.2. LHDC V5 encoder и legacy LHDC libraries

| Файл | Runtime-путь | Функционал | Связь с задачей |
|---|---|---|---|
| liblhdcv5BT_enc.so | /system/lib64/liblhdcv5BT_enc.so | Небольшой Bluetooth-facing V5 encoder API. В анализируемом ELF экспортируются lhdcv5BT_get_handle, lhdcv5BT_init_encoder, lhdcv5BT_set_bitrate, lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate, lhdcv5BT_get_bitrate, lhdcv5BT_adjust_bitrate, lhdcv5BT_encode. | Интерфейс, через который QTI задаёт target/max/min и получает bitrate. |
| liblhdcv5.so | /system/lib64/liblhdcv5.so | Основная реализация Savitech LHDC V5: init, encode, target/max/min bitrate index, ABR adjust, получение target/current bitrate, DSP/FFT/filters и другие внутренние алгоритмы. | Реализует target index, ABR и кодирование. |
| liblhdcBT_enc.so | /system/lib64/liblhdcBT_enc.so | Похожий Bluetooth encoder front-end для legacy LHDC, не V5. Имеет lhdcBT_set_bitrate, max, adjust и get bitrate exports. | Legacy API; нужен для сравнения с V5 либо при использовании legacy codec. |
| liblhdc.so | /system/lib64/liblhdc.so | Большая legacy LHDC encoder implementation; строки указывают на более старый LHDC build, есть legacy/LLAC API. | Legacy backend; не является основным V5 backend. |

В анализируемом образце liblhdcv5BT_enc.so обнаружены следующие **ELF virtual addresses**:

| Экспорт | ELF VA в образце | Назначение |
|---|---:|---|
| lhdcv5BT_get_handle | 0x30a8 | Получить/обратиться к encoder handle |
| lhdcv5BT_get_bitrate | 0x320c | Получить текущий bitrate |
| lhdcv5BT_set_bitrate | 0x32f4 | Установить целевой bitrate index |
| lhdcv5BT_set_max_bitrate | 0x349c | Задать верхний предел target bitrate |
| lhdcv5BT_set_min_bitrate | 0x35f8 | Задать нижний предел target bitrate |
| lhdcv5BT_adjust_bitrate | 0x36dc | ABR / адаптация битрейта |
| lhdcv5BT_init_encoder | 0x3cf0 | Инициализировать encoder |
| lhdcv5BT_encode | 0x3f34 | Кодировать PCM |

**Проверка бинарников обновлена:** SHA-256, вычисленные непосредственно по четырём ELF-файлам в исследованных ELF-копиях, совпали с хэшами соответствующих библиотек из диагностических метаданных устройства. Для V5 encoder это `e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab`, для V5 core — `63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606`; совпадение также подтверждено для legacy пары. Поэтому исследовательские ELF-образцы в текущем репозитории совпадают с device SHA-256. При этом ELF VA всё равно не равен файловому offset и не равен абсолютному адресу процесса: перед native hook/patch нужно учитывать ELF load bias, ASLR и runtime mapping.

## 5. Runtime paths и точные device hashes

### 5.1. Фактически загруженные библиотеки

Диагностические process maps содержит process maps com.android.bluetooth (PID в данном capture — 25659). В нём видны:

- /system_ext/lib64/libbluetooth_qti.so;
- /system/lib64/libbluetooth_qti_jni.so;
- /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so;
- /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.0.so;
- /system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so;
- /system/lib64/liblhdcv5.so;
- /system/lib64/liblhdcv5BT_enc.so;
- /system/lib64/liblhdc.so;
- /system/lib64/liblhdcBT_enc.so.

Отдельно ранее в maps процесса HCI service был виден /vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so. В более раннем maps-capture также встречались интерфейсные библиотеки /system/lib64/vendor.qti.hardware.bluetooth.audio-V1-ndk.so, /system/lib64/android.hardware.bluetooth.audio-V2-ndk.so и Android HIDL API /system/lib64/android.hardware.bluetooth@1.0.so и @1.1.so. Это generated framework/interface wrappers, а не реализация LHDC encoder.

### 5.2. SHA-256 файлов, зафиксированных на устройстве

Эти SHA-256 записаны в метаданных диагностического захвата. Это хэши фактических файлов по runtime-путям на момент capture; libbluetooth_qti.so здесь уже является активной patched overlay-версией:

| Runtime-файл | SHA-256 устройства |
|---|---|
| /system/lib64/liblhdcv5.so | 63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606 |
| /system/lib64/liblhdcv5BT_enc.so | e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab |
| /system/lib64/liblhdc.so | 3cdc73f296a56864e245dfca8385d2d4f9a21793d05336c754779802b984573a |
| /system/lib64/liblhdcBT_enc.so | 228e9f7393d528917dcdc2d49f7a4ec39571ad53ff486dcfdee78c3b33520692 |
| /system_ext/lib64/libbluetooth_qti.so | 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 |
| /system/lib64/libbluetooth_qti_jni.so | e8e2f844945c30be820b07e3a351164d8d42cdf160045d857d48a79c43c15340 |

Хэш QTI совпадает с известным результатом whitelist-патча. SHA-256 всех четырёх проанализированных encoder ELF пересчитан непосредственно по бинарным файлам и совпадает с device SHA-256 из диагностических метаданных; следовательно, исследованные файлы побайтно соответствуют библиотекам, зафиксированным на устройстве. Перед использованием ELF VA для native hook/patch следует сверить SHA-256 конкретного файла и определить runtime load bias.

## 6. Что показали runtime-логи о native bitrate

### 6.1. Peer capabilities

В диагностическом logcat при разборе LHDC V5 capabilities записано:

- peer Max Bit Rate: **1000 Kbps**;
- peer Min Bit Rate: **64 Kbps**;
- sample rate: 48 kHz;
- bit depth: 24;
- stereo;
- frame length: 5 ms в показанном событии.

Это подтверждает, что в этом сеансе peer объявил диапазон до 1 Мбит/с. Это не доказывает, что текущий поток передавал 900 кбит/с или 1 Мбит/с.

### 6.2. Maximum target и current target — разные параметры

В том же логе за 23.12.2026 видны отдельные вызовы lhdcv5BT_set_max_bitrate и lhdcv5BT_set_bitrate.

Наблюдения по времени:

| Время device log | QTI selected quality / cap | Encoder max setter | Encoder target setter | Следующее active codec событие |
|---|---|---|---|---|
| 22:04:16 | final quality mode=ABR | LHDCV5_QUALITY_HIGH | LHDCV5_QUALITY_LOW4 | codecSpecific1=0x8004 |
| 22:05:07 | final quality mode=HIGH (900 Kbps) | LHDCV5_QUALITY_HIGH | LHDCV5_QUALITY_LOW3 | codecSpecific1=0x8003 |
| 22:06:12 | final quality mode=HIGH (900 Kbps) | LHDCV5_QUALITY_HIGH | LHDCV5_QUALITY_LOW3 | codecSpecific1=0x8003 |
| 22:09:00 | final quality mode=HIGH (900 Kbps) | LHDCV5_QUALITY_HIGH | LHDCV5_QUALITY_LOW3 | codecSpecific1=0x8003 |

Это центральный диагностический факт. Выбор HIGH как **максимального разрешённого предела** не означает, что текущий encoder target тоже стал HIGH. В 900-тестах QTI задаёт max=HIGH, но target остаётся LOW3. Точное значение в кбит/с для enum LOW3 по этому набору данных не установлено; не выводить его из названия без сопоставления с таблицей enum именно этой версии firmware.

Следовательно, следующий анализ должен выяснить:
1. Почему A2DP_VendorAdjustCodecLhdcV5 / A2dpLhdcToHalConfig формируют max HIGH, но target LOW3 при запросе 900.
2. Откуда выбирается target enum: входной codecSpecific1, quality mode, отдельный vendor config, default/ABR state или последующее adjust.
3. Что возвращает lhdcv5BT_get_bitrate сразу после init, set bitrate и во время encode.
4. Как target index и active codec callback связаны или почему callback остаётся 0x8003.

Не надо форсировать значение setter без понимания handle lifetime, аргументов и влияния ABR.

### 6.3. Более ранние captures — разные тесты

В отдельных Bluetooth captures зафиксированы разные состояния:

| Файл | Наблюдавшееся состояние |
|---|---|
| after900_bluetooth.txt | active codecSpecific1=0x8003, LOW_256, 256000 bit/s |
| negotiate900_bluetooth.txt | active codecSpecific1=0x8004, LOW_320, 320000 bit/s |
| 900reboot_bluetooth.txt | active codecSpecific1=0x8004, LOW_320, 320000 bit/s |

Это отдельные captures, не одна последовательность и не одно состояние. Не объединять их в утверждение, что активный битрейт был одновременно 256 и 320 кбит/с.

В negotiate900_logcat.txt и 900reboot_logcat.txt также найдены peer max=1000/min=64, ABR/encoder setters и строки LHDC not enabled in offload currently в одном из прежних captures. Это подтверждает программный encoder path для исследуемого теста; глобальный флаг A2DP offload сам по себе не доказывает hardware offload LHDC.

### 6.4. Предупреждение is_support_lhdc5

В диагностическом logcat в 22:04:16 появляется is_support_lhdc5: can not support lhdc 5.0, хотя process maps показывает загруженный libbluetooth_qti.so с SHA патченной библиотеки, а затем logcat показывает распознанный LHDC V5 codec config и вызовы V5 encoder.

Пока не установлено, к какому конкретному check/context относится эта ошибка и почему она сосуществует с последующим V5 runtime. Не использовать её отдельно как доказательство, что whitelist patch вообще не сработал. Её нужно исследовать совместно с call site, условиями и тем, кто пишет log tag.

## 7. Что именно проверяли в логах и при каких условиях

### 7.1. Состав диагностического capture

Диагностический набор содержит device/build metadata, process maps, Android logcat и LSPosed runtime records.

- device.txt: параметры устройства/сборки и SHA-256 библиотек; capture start указан как 2026-12-23 21:59:41.
- maps.log: process maps com.android.bluetooth; в этом файле PID 25659.
- logcat.txt: logcat с A2DP, QTI LHDC V5, encoder и LSPosed событиями; интересующий участок приблизительно 22:04:11–22:09:00.
- modules_2026-12-23T21_59_43.29838.log: runtime/LSPosed диагностический журнал, в том числе scope/process hook startup и запись выбранных настроек.
- status.txt: stop timestamp 2026-12-23 22:09:04.

Это пассивный диагностический сеанс: `logcat.txt` содержит события запуска и подключения Bluetooth, согласование LHDC V5, изменения codec preference и вызовы encoder API. Публичная документация содержит только необходимые обезличенные наблюдения; идентификаторы Bluetooth-устройств и полные сырые дампы не воспроизводятся.

### 7.2. Остальные диагностические captures

В более ранних диагностических captures:

- *_bluetooth.txt — снимки Bluetooth state/dumpsys, включая mCodecConfig, codecSpecific1, quality mode и bitrate. Точная команда/задержка до получения каждого старого файла отдельно не записана, поэтому не приписывать им неподтверждённое «через 3 секунды после выбора».
- *_logcat.txt, log.txt, new_log.txt, lhdc-full.txt, lhdc_failure_log.txt — logcat-style traces / diagnostic logs. В новых captures время указано в threadtime; для части старых файлов точное время начала/условие захвата неизвестно.
- *_flinger.txt, audio_flinger_now.txt — AudioFlinger dumps.
- *_policy.txt, audio_policy_now.txt — audio policy dumps.
- btsnoop_hci.log, btsnoop_hci2.log — HCI snoop captures; не публиковать их содержимое без удаления Bluetooth identifiers.
- bt_audio_filtered.txt, lhdc-select.txt — вспомогательные filtered/selected diagnostic captures; перед интерпретацией проверять происхождение и формат.

Названия файлов отражают тип ожидаемого снимка, но не гарантируют одинаковые ROM state, момент подключения, выбранный режим или задержку после нажатия. При сравнении всегда фиксировать имя файла, device timestamp, активный codec config и условия подключения отдельно.

### 7.3. Воспроизводимый сбор нового capture через ADB/CMD

Для точного сравнения полезно выполнять один тестовый выбор при непрерывном воспроизведении музыки. Перед действием очистить logcat, затем после действия получить снимки. Время между действием и dump нужно записывать в заметку рядом с именем файла.

~~~bat
adb logcat -c
~~~

После начала теста/выбора качества:

~~~bat
adb logcat -d -v threadtime > lhdc_logcat.txt
adb shell dumpsys bluetooth_manager > lhdc_bluetooth.txt
adb shell dumpsys media.audio_policy > lhdc_policy.txt
adb shell dumpsys media.audio_flinger > lhdc_flinger.txt
adb shell pidof com.android.bluetooth
~~~

После получения актуального PID из последней команды:

~~~bat
adb shell su -c "grep -E 'liblhdc|libbluetooth_qti|vendor.qti.hardware.bluetooth' /proc/<PID>/maps" > bluetooth_maps.txt
adb shell su -c "sha256sum /system/lib64/liblhdcv5.so /system/lib64/liblhdcv5BT_enc.so /system/lib64/liblhdc.so /system/lib64/liblhdcBT_enc.so /system_ext/lib64/libbluetooth_qti.so /system/lib64/libbluetooth_qti_jni.so" > bluetooth_library_hashes.txt
~~~

Для extraction точного encoder binary на ПК для локального read-only анализа:

~~~bat
adb shell su -c "cp /system/lib64/liblhdcv5BT_enc.so /data/local/tmp/liblhdcv5BT_enc.so"
adb pull /data/local/tmp/liblhdcv5BT_enc.so lhdcv5BT_enc_device.so
adb shell su -c "cp /system/lib64/liblhdcv5.so /data/local/tmp/liblhdcv5.so"
adb pull /data/local/tmp/liblhdcv5.so liblhdcv5_device.so
~~~

Сначала сохранить SHA-256 исходных файлов, затем извлечь символы/ELF metadata. В предыдущем extraction test chmod 644 завершился Operation not permitted, но adb pull самого скопированного файла работал; менять chmod для такого read-only анализа не требуется. Не загружать proprietary vendor binaries в публичный репозиторий. Сырые HCI/logcat dumps предварительно очищать от адресов, имён устройств и другой приватной metadata.

## 8. QTI zero-limit normalization: причина, бинарные изменения и runtime-проверка

### 8.1. Peer P7 и смысл нулевых ограничений

В сохранённом HCI capability response LHDC V5 поле P7 равно `0x06`: биты верхнего и нижнего bitrate limits не задают явного ограничения. Для исследуемого QTI build нулевой max означает отсутствие верхнего ограничения (до index 8 / 1000 кбит/с), а нулевой min — отсутствие нижнего ограничения (index 0 / 64 кбит/с). Это не означает, что encoder должен всегда работать на 1000 кбит/с: нули описывают границы допустимого диапазона, а не текущую цель.

Внутренняя нормализация QTI хранит качество в шкале со смещением `+4`. При запросе index 7 значение `x24=11`. Старые max/min lookup thresholds были заданы в обычной шкале индексов, но сравнивались с `x24` без приведения шкал. При нулевом max lookup возвращал `x25=7`; сравнение `11 > 7` приводило к записи index 3 / `0x8003` в сохранённую user config. Так запрос 900 кбит/с ограничивался до LOW_256 ещё до передачи target в encoder.

### 8.2. Runtime-структура и подтверждённая точка clamp

Read-only Frida trace на проверенной ARM64 `libbluetooth_qti.so` зафиксировал один активный QTI config object:

- `object+0xc8` — active `codecSpecific1`;
- `object+0x1c8` — saved user `codecSpecific1`;
- `object+0x208` — secondary config;
- `x24=11` — quality index 7 со внутренним смещением +4;
- max clamp записывал `0x8003` в saved user config на VA `0x490944`;
- после clamp min lookup возвращал 0; затем saved user config копировалась в active config.

Вход normalization содержал saved user value `0x8007`, тогда как active config до clamp оставался `0x8003`. Это связывает входящий запрос с точным clamp-условием, а не только с последующим callback.

### 8.3. Коррекция lookup tables

Исправление меняет 8 инструкций ARM64 в QTI caller-side library. Новые пороги приведены к внутренней шкале `index+4`:

| Поле P7 | Код поля | Corrected threshold |
|---|---:|---:|
| Max | 0x00 | 12 — no upper cap / 1000 |
| Max | 0x10 | 9 — 400 |
| Max | 0x20 | 10 — 500 |
| Max | 0x30 | 11 — 900 |
| Min | 0x00 | 4 — no lower floor / 64 |
| Min | 0x40 | 5 — 128 in this firmware |
| Min | 0x80 | 7 — 256 |
| Min | 0xC0 | 9 — 400 |

Точные byte replacements и соответствие ELF VA/file offset вынесены в [карту native-библиотек](NATIVE_LIBRARY_MAP.ru.md), чтобы не дублировать бинарную карту здесь. Таблица bitrate в `liblhdcv5.so` не менялась: 48-kHz backend table уже содержит 900 и 1000 кбит/с.

### 8.4. Проверка на stock и whitelist-patched QTI binary

Сравнение offline ELF из приватного исследовательского репозитория показало:

- stock ARM64 `libbluetooth_qti.so`: SHA-256 `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734`;
- whitelist-patched ARM64 library: SHA-256 `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`;
- размер обоих файлов: 6,980,240 bytes;
- различаются ровно 4 bytes в диапазоне `0x48E228–0x48E22B` — существующий whitelist patch;
- исходные 8 инструкций zero-limit patch sites побайтно одинаковы в stock и whitelist-patched binaries.

Следовательно, известные zero-limit patch offsets и исходные instruction bytes присутствуют в обеих сравниваемых ARM64 копиях. Это не доказывает runtime-поведение stock библиотеки: все runtime Frida tests до сих пор выполнялись на уже whitelist-patched библиотеке.

Расчётные SHA-256 для офлайн-кандидатов после добавления тех же 8 zero-limit replacements:

| Вариант | SHA-256 после zero-limit patch | Статус |
|---|---|---|
| stock + zero-limit patch | `152e6f8365e6d5d64a67e510a677f187385340a46af2ba988f67bf8143a2779b` | Вычислен по stock sample; не установлен и не runtime-tested |
| whitelist patch + zero-limit patch | `6bdf15cd260af4485c036e043ac89e1347373fd7882b1ff0e91e2392bc5a5727` | Офлайн-кандидат; не установлен и не runtime-tested |

Нельзя утверждать, что zero-limit correction проверен на немодифицированном runtime QTI. В текущем тесте whitelist patch оставался необходимой базовой частью конфигурации, позволяющей LHDC V5 software path работать на этом устройстве.

### 8.5. Временная runtime-проверка в памяти процесса

`tools/frida/lhdc_qti_zero_limit_runtime_test.js` проверяет ARM64 process, размер QTI module `0x7d4000` и все 8 исходных instruction words до записи. Скрипт отказывается при неожиданном или смешанном наборе байтов, использует `Memory.patchCode`, затем проверяет все 8 замен. Он не записывает файл на диск и не меняет Android-разделы; перезапуск `com.android.bluetooth` или reboot возвращает исходный код в памяти.

После успешной проверки Frida hooks зафиксировали:

| Encoder API | Полученный index | Return status |
|---|---:|---:|
| `lhdcv5BT_set_max_bitrate` | 7 | 0 |
| `lhdcv5BT_set_min_bitrate` | 0 | 0 |
| `lhdcv5BT_set_bitrate` | 7 | 0 |

Отдельный Bluetooth dump после переключения на 900 сообщил `mCodecSpecific1=32775 (0x8007)`, `Current Codec: LHDC V5`, `mIsPlaying=true`, а QTI state — `HIGH_900` и `900000`. В A2DP history codec config стал `0x8007`; audio state перезапустился между STOPPED и STARTED с паузой около 879 ms. Это согласуется с короткой перенастройкой потока.

**Что доказано:** исправленная нормализация пропускает запрос 900 до V5 encoder target setter; setter возвращает status 0; активная Bluetooth codec config и QTI-reported bitrate state становятся HIGH_900 / 900000.

**Что ещё не доказано:** фактический медиапоток после этого теста не измерен отдельным HCI/RTP packet-rate capture; `get_bitrate` не был hooked в той же сессии, а 1-Mbit/s mode не проверялся. Поэтому результат не следует описывать как окончательно измеренный wire bitrate 900 кбит/с.

### 8.6. Граница LSPosed и Magisk

Java/Xposed API не перехватывает произвольные C/C++ функции и не может сам по себе записать native instruction patch. Включение этого исправления в LSPosed APK возможно через отдельный JNI/NDK helper, работающий внутри `com.android.bluetooth`, но он должен:

- дождаться загрузки точной `libbluetooth_qti.so` и выполнить patch до первого вызова normalization;
- проверять целевое устройство/build, ABI, SHA-256 либо иные достаточно строгие build identifiers;
- проверить все 8 исходных instruction words до записи и все 8 новых после записи;
- корректно менять protection flags страницы кода, очищать instruction cache и восстанавливать исходные permissions;
- обрабатывать повторный вызов, partial state, ошибки загрузки и безопасный отказ;
- поддерживать как stock SHA, так и whitelist-patched SHA только после отдельной проверки.

Текущий APK LSPosed содержит Java mapping и диагностические hooks, но **не содержит** native helper и не выполняет zero-limit patch. Тестовый Frida script — отдельный инструмент и не является частью APK.

Базовый Magisk ZIP продолжает отвечать за три системных исправления: Xiaomi feature flag, Qualcomm LHDC V5 whitelist и QTI A2DP audio-policy routing. LSPosed не заменяет эти системные prerequisites. Его native in-memory patch, если будет реализован и проверен, может работать совместно с Magisk overlay: whitelist patch находится по offset `0x48E228`, а 8 zero-limit patch sites — в других диапазонах того же QTI ELF.


## 9. Источники и связанные материалы

- Основной проект Magisk/LSPosed: [Magisk-Module-Fixing-LHDC-on-Xiaomi](https://github.com/ENEIZEM/Magisk-Module-Fixing-LHDC-on-Xiaomi).
- [Runtime LSPosed report](LSPOSED_RUNTIME_DIAGNOSTICS.ru.md).
- [Карта Bluetooth-библиотек и exports](NATIVE_LIBRARY_MAP.ru.md).
- [Выводы по логам с условиями сбора](LOG_FINDINGS.ru.md).
- [Общие технические выводы](RESEARCH.ru.md).
- В `classes2.dex` исследованы Smali-классы `BluetoothLHDCAudioQualityPreferenceController` и `BluetoothA2dpConfigStore` системного `Settings.apk`.
- Публичный ориентир Savitech/AOSP V5 encoder source изучался только как сравнительный reference; он не доказывает полное совпадение с proprietary Qualcomm build. При расхождении приоритет имеют точный runtime binary и logs этого устройства.

## 10. Числовые индексы и backend bitrate table при 48 kHz

Новый Bluetooth dump подтверждает, что для этой прошивки при 48 kHz:
- active codecSpecific1 0x8003;
- LHDC V5 quality mode LOW_256;
- transmission-bitrate field 256000, что в этом выводе соответствует 256 kbit/s;
- Config 48000 / 24 / stereo, playback active.

История одного dump показывает переход от 0x8004 в 23:57:54.243/23:57:55.160 к 0x8003 в 23:59:00.873 и далее. Старые независимые captures с 0x8004 сообщали LOW_320 / 320 kbit/s. В сочетании со старым QTI logcat, где при 900-kbit/s request target setter получал LOW3, это даёт capture-to-capture соответствие LOW3 → 0x8003 → LOW_256 / 256 kbit/s и LOW4 → 0x8004 → LOW_320 / 320 kbit/s. Ранее в этом документе числовая привязка LOW3/LOW4 обозначалась неизвестной; теперь она уточнена для проверенного 48-kHz runtime, но не считается универсальной для иных build/sample rate.

Новый dump отдельно показывает TxQueue flushed/dropped/dropouts = 0/0/0, underflow = 1 и 1440 underflow bytes; PCM read bytes отличаются на 1440. Счётчик encoder Packet counts expected/dropped = 0/2266 не интерпретировать как 2266 потерянных пакетов: его семантика не установлена и он не совпадает с отдельными TxQueue drop counters.

Пользовательские SHA-256 трёх runtime-библиотек и PID записаны в [LOG_FINDINGS](LOG_FINDINGS.ru.md). Ошибка чтения maps объясняется пустой переменной PID в Windows CMD → su -c command; см. исправленный двухшаговый пример в отчёте логов.

Повторяемый read-only анализ выполняется через [tools/inspect_bt_dump.py](../tools/inspect_bt_dump.py); ELF metadata/disassembly — через [tools/inspect_elf.py](../tools/inspect_elf.py) и llvm-objdump. Исходный Bluetooth dump и proprietary binaries в репозиторий не добавлялись.

### Backend lookup table 48 kHz

Статически извлечённый g_bitrate_table_48k в backend liblhdcv5.so содержит индекс 3 → 256 и индекс 4 → 320 (единицы таблицы — kbit/s). Это согласуется с живыми dumpsys captures LOW_256 / 256 kbit/s и LOW_320 / 320 kbit/s. Таблица является build-specific справочным массивом, не заменяет runtime readback и не доказывает идентичное поведение при другой частоте дискретизации. Повторное извлечение: [tools/extract_elf_tables.py](../tools/extract_elf_tables.py).
## 11. Peer capabilities и активная конфигурация

Новый dumpsys показывает, что во всех сохранённых событиях активного mCodecConfig LHDC V5 поле mCodecSpecific1 равно 0x8003, а отдельные mCodecsLocalCapabilities и mCodecsSelectableCapabilities содержат 0x8004. Активный encoder state — LOW_256 / 256000 при 48 kHz / 24 bit / stereo. Следовательно, 0x8004 в capabilities не является доказательством работы на 320 kbit/s; это только доступный профиль.

Новый logcat (12-24 00:22:23.693 — 00:24:16.120) содержит 2115 сообщений LHDC not enabled in offload currently, 2115 успешных строк Output frames(4) encoded pkt len(648) и 6345 сообщений о недостаточном количестве queued samples при накоплении четырёх кадров. TxQueue drop/dropout counters равны нулю; один underflow на 1440 bytes отмечен отдельно, но его причинная связь с битрейтом не установлена. Общий флаг A2DP offload не доказывает offload LHDC V5; этот capture показывает программный encoder path.

В том же logcat нет сообщений о lhdcv5BT_set_bitrate, max/min setters или lhdcv5BT_get_bitrate; это не доказывает, что функции не вызывались. Запись начинается после части событий codec selection, а аргументы и return values native API не захватывались. Дальнейший пассивный logcat без runtime instrumentation будет повторять известный результат. Следующий исследовательский шаг — read-only runtime observation аргументов target/max/min setters и результата getter в одной сессии; учитывать, что QTI загружает V5 API динамически через dlopen/dlsym.

Отдельно: известный runtime hook reverse/current-row reader в BluetoothQualityDialogPreferenceController ранее не был найден. Поэтому неправильное отображение выбранного пункта в меню (например, Auto визуально показывает 900) может быть проблемой обратного readback/UI, не фактической конфигурации кодека. Для этого нового dump фактическое состояние всё равно остаётся 256 kbit/s. Для диагностики нужно разделить UI readback и фактический encoder readback; не считать надпись меню доказательством рабочего bitrate.

Не менять таблицу g_bitrate_table_48k только ради установки 900: она содержит валидные entries, включая индекс 3 → 256 и индекс 7 → 900. Сейчас неизвестно, на каком native этапе запрос 900 превращается в активный 0x8003; точное место патча ещё не доказано.


## 12. Runtime maps и адреса encoder API

Новый /proc/19024/maps подтверждает, что в одном процессе com.android.bluetooth одновременно отображены libbluetooth_qti.so, libbluetooth_qti_jni.so, liblhdcv5BT_enc.so и liblhdcv5.so.

V5 encoder mapping начинается с 0x6fe1fe0000 (file offset 0); executable-сегмент начинается с 0x6fe1fe3000 (file offset 0x3000). При ELF load bias 0x6fe1fe0000 получаются текущие адреса PID 19024:

| V5 API | ELF VA | Runtime address |
|---|---:|---:|
| get_bitrate | 0x320c | 0x6fe1fe320c |
| set_bitrate | 0x32f4 | 0x6fe1fe32f4 |
| set_max_bitrate | 0x349c | 0x6fe1fe349c |
| set_min_bitrate | 0x35f8 | 0x6fe1fe35f8 |
| adjust_bitrate | 0x36dc | 0x6fe1fe36dc |

Адреса привязаны к PID/ASLR и изменятся после перезапуска Bluetooth. Новый Frida-инструмент разрешает экспорты по имени и не хардкодит эти адреса.

QTI map начинается с 0x700461e000; executable segment начинается с 0x7004799000 с file offset 0x17b000. Ранее найденный QTI getter/report участок около ELF VA 0x493620–0x493760 соответствует ориентировочно 0x7004ab4620–0x7004ab4760. Это область чтения/отображения bitrate, не patch site.

### Read-only runtime trace

В tools/frida/lhdc_v5_trace.js добавлен Frida-скрипт для прямого перехвата экспортов V5 encoder. Он регистрирует handle, target/max/min index, status setter-функций, значение из выходного указателя get_bitrate, queue length adjust_bitrate и короткий стек вызывающих функций как module+offset.

Публичный исходник Savitech LHDC V5 AOSP показывает ожидаемые формы API: set_bitrate(handle, bitrate_index), set_max_bitrate(handle, max_index), set_min_bitrate(handle, min_index), get_bitrate(handle, uint32_t *bitrate) и adjust_bitrate(handle, queue_len). Это upstream reference для формы интерфейса; конкретный proprietary runtime ELF остаётся главным источником истины. Прямой перехват entry point encoder-функции наблюдает вызовы и через dlopen/dlsym, даже если у QTI caller нет обычной PLT relocation на эти symbols.

Запуск из Windows CMD; нужен совместимый Frida client и запущенный Frida server на телефоне:

~~~bat
frida -U -p 19024 -l tools/frida/lhdc_v5_trace.js > lhdc_native_trace.txt 2>&1
~~~

Подключить LHDC V5 и начать воспроизведение до attach. После успешного attach выбрать 900 один раз, продолжить воспроизведение несколько секунд и остановить Frida через Ctrl+C. Затем отдельно сохранить конечное состояние:

~~~bat
adb shell dumpsys bluetooth_manager > lhdc_after_native_trace.txt
~~~

PID обновлять, если Bluetooth service перезапускался. Скрипт не меняет arguments, return values, память или бинарные файлы. Ошибка attach либо отсутствие экспорта — ошибка instrumentation, а не доказательство отсутствия API.

### Как трактовать результат и ограничения

Предыдущие read-only trace scripts помогли проследить config lifecycle, user config, peer P7 parsing и нормализацию. Их назначение и точные ссылки описаны в [tools/README.md](../tools/README.md) и [tools/README.ru.md](../tools/README.ru.md). Итоговая проверка изменила только память текущего Bluetooth process; это не постоянный binary patch.

Нельзя заменять все вызовы target index 3 на 7: это нарушит выбор 256 кбит/с и потенциально Auto/ABR. Исправление меняет только таблицы нормализации peer min/max limits и сохраняет явные ограничения. Офлайн-патчер для этой коррекции пока не интегрирован в Magisk installer или LSPosed APK.

Чтобы считать результат полным end-to-end доказательством, требуется согласовать native `get_bitrate` readback и независимый packet-level measurement после исправления. Затем отдельно проверить index 8 / 1 Мбит/с. Текущий результат ограничен ARM64 QTI build и не должен переноситься на другую прошивку без новых SHA-256/byte-signature checks.

