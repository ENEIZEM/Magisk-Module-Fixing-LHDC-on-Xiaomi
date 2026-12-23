**Языки**: Русский (основной отчёт). Английское резюме: [NATIVE_BITRATE_INVESTIGATION.md](NATIVE_BITRATE_INVESTIGATION.md).

# Исследование native-цепочки LHDC V5 и фактического битрейта

Дата обновления: 23.12.2026

## 1. Область и проверенная конфигурация

Цель исследования — добиться корректного применения выбранного качества LHDC V5, не подменяя отображаемое состояние и не маскируя фактический битрейт.

- Устройство: Xiaomi Redmi Note 12 Pro 4G, модель **2209116AG**, codename **sweet**.
- SoC: Qualcomm SM7150; board platform: **sm6150**.
- ОС: Android 13 / SDK 33; HyperOS **V816.0.34.0.THGMIXM**.
- Bluetooth-путь: A2DP, LHDC V5, программное кодирование.
- Наушники: поддержка LHDC V5 и заявленная поддержка битрейта до 1 Мбит/с в этом кодеке.

Результаты нельзя переносить на другую модель или сборку без повторной проверки хэшей и runtime-путей. Документ описывает диагностические факты, а не утверждает, что 900 кбит/с или 1 Мбит/с уже работают.

## 2. Итог на текущий момент

**Исправлено и подтверждено:** прямое преобразование пункта меню Settings в vendor-индекс качества LHDC. LSPosed отправляет для выбора 900 кбит/с **codecSpecific1=0x8007**, и это значение доходит через Android Bluetooth Java API до A2dpNativeInterface. JNI-обёртка возвращает **true**.

**Не исправлено:** после запроса 900 следующее событие активной конфигурации по-прежнему содержит **codecSpecific1=0x8003**. В свежем native-логе QTI выбирает максимальный режим **HIGH (900 Kbps)**, однако одновременно вызывает encoder setter целевого режима с **LHDCV5_QUALITY_LOW3**. Значит, проблема больше не находится в начальном Java-маппинге Settings; исследовать нужно native-конвертацию QTI и параметры, передаваемые в V5 encoder.

**Не доказано:** что запрос отклоняют именно наушники. Возврат true из Java/JNI API также не доказывает применение режима. Не следует считать значение в меню, isSelectable=true, выбранный maximum cap или успешный JNI return доказательством фактического битрейта.

## 3. Как исследовался Settings.apk

Проверялся системный файл:

- Путь: **/system_ext/priv-app/Settings/Settings.apk**.
- SHA-256: **74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1**.
- Изучаемый DEX: **classes2.dex**.

### 3.1. DEX и Smali

В MT Manager APK был открыт через **DEX Editor++**, затем в `classes2.dex` изучены Smali-классы из переданных для анализа файлов:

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

Таблица ресурсов `resources.arsc` открывалась в MT Manager через обычный **Arsc Editor** (не Arsc Editor+). Arsc Editor+ для этого файла выдавал сообщение “No a dex or arsc project”.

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

Библиотеки ниже исследовались как ELF-файлы из ENEIZEM/lhdc/lhdc-bins/ и lhdc-analysis/, а затем сопоставлялись с путями из runtime maps. SHA в таблицах репозитория — Git blob ID, если явно не указано «SHA-256 устройства». Blob ID не является SHA-256 файла.

### 4.1. QTI / Android Bluetooth stack и transport wrappers

| Файл в исследовательском репозитории | Runtime-путь на устройстве | Роль | Влияние на битрейт / приоритет |
|---|---|---|---|
| lhdc-bins/bluetooth_impl_qti.so | /vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so | Qualcomm HCI UART HAL: транспорт с контроллером, firmware patch download, QMI и инициализация Bluetooth controller. | Не содержит изучаемой логики LHDC quality/encoder. Не кандидат для исправления битрейта. |
| lhdc-bins/libbluetooth_qti_jni.so | /system/lib64/libbluetooth_qti_jni.so | JNI-мост Android Bluetooth Java ↔ native QTI. Есть строки и API-переходы setCodecConfigPreferenceNative, getCodecSpecific1/2/3/4 и A2DP callbacks. | Важен как последний проверенный Java/JNI handoff. LSPosed видит 0x8007 на входе и true на выходе wrapper, но active callback остаётся 0x8003. Нет доказательств, что JNI меняет encoder target. |
| lhdc-bins/qti_audio_2_1.so | /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.1.so | Сгенерированные HIDL proxy/stub/interface wrappers для QTI Bluetooth Audio Provider. | Транспорт интерфейса, не реализация bitrate algorithm. Низкий приоритет. |
| lhdc-bins/qti_audio_2_0.so | /system_ext/lib64/vendor.qti.hardware.bluetooth_audio@2.0.so | Более старая HIDL версия provider/port/factory wrappers. | Транспорт/совместимость, не сам LHDC V5 encoder. Низкий приоритет. |
| lhdc-bins/qualcomm_audio_1_0.so | /system_ext/lib64/com.qualcomm.qti.bluetooth_audio@1.0.so | Legacy Qualcomm Bluetooth Audio interface wrappers. | Не найдена как точка управления целевым битрейтом. Низкий приоритет. |
| libbluetooth_qti.so (корень репозитория lhdc) | Offline stock copy; runtime path на устройстве: /system_ext/lib64/libbluetooth_qti.so | 64-битный исходный QTI Bluetooth stack без whitelist-патча. | Базовый образ для diff: отличается от qti64_patched.so только 4 байтами в точке whitelist-патча 0x48E228. |
| libbluetooth_qti2.so (корень репозитория lhdc) | Offline stock copy; 32-bit runtime path: /system_ext/lib/libbluetooth_qti.so | 32-битный исходный QTI Bluetooth stack без whitelist-патча. | Базовый образ для diff: отличается от qti32_patched.so только 6 байтами в точке whitelist-патча 0x2EB9C2. |
| qti64_patched.so | Offline patched copy; runtime path на устройстве: /system_ext/lib64/libbluetooth_qti.so | 64-битный QTI Bluetooth stack с применённым whitelist-патчем для sweet. | **Высокий приоритет для исследования native-конвертации.** Содержит строки/функции, относящиеся к LHDC V5 A2DP config, quality adjustment и вызовам V5 encoder API. |
| qti32_patched.so | Offline patched copy; 32-bit runtime path: /system_ext/lib/libbluetooth_qti.so | 32-битная версия QTI stack с тем же whitelist fix. | Для текущего 64-битного runtime-процесса вторична; нужна для совместимости ABI, если 32-bit путь реально используется. |
| bluetooth32.so, bluetooth64.so | Точные runtime-пути не установлены | Небольшие ELF stub/framework helper binaries. Имеют строки-зависимости Android Bluetooth audio/HCI interfaces; изученные таблицы не показали полезных LHDC bitrate exports. | Не приоритетны. Не следует приписывать им логику энкодера без дополнительной проверки. |

#### libbluetooth_qti.so: главный caller-side кандидат

В QTI бинарнике найдены строки/символические имена, относящиеся к:

- A2DP_VendorAdjustCodecLhdcV5;
- A2dpLhdcToHalConfig;
- lhdcv5BT_set_bitrate, lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate, lhdcv5BT_get_bitrate, lhdcv5BT_adjust_bitrate;
- MaxTargetBitrate_400k, MaxTargetBitrate_500k, MaxTargetBitrate_900k;
- сообщениям о downgrade/adjust quality mode на основе maxTargetBitrate.

Эти имена указывают на участок, где Android/QTI codec configuration переводится во внутреннюю конфигурацию HAL/encoder. Это наиболее перспективный caller-side участок, но одних строк из бинарника недостаточно, чтобы утверждать точное условие или смещение, ответственное за данный баг.

### 4.2. Savitech encoder и legacy LHDC libraries

| Файл | Runtime-путь | Функционал | Приоритет |
|---|---|---|---|
| lhdc-analysis/liblhdcv5BT_enc.so | /system/lib64/liblhdcv5BT_enc.so | Небольшой Bluetooth-facing V5 encoder API. В анализируемом ELF экспортируются lhdcv5BT_get_handle, lhdcv5BT_init_encoder, lhdcv5BT_set_bitrate, lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate, lhdcv5BT_get_bitrate, lhdcv5BT_adjust_bitrate, lhdcv5BT_encode. | **Наивысший приоритет для encoder-side исследования.** Это интерфейс, через который QTI задаёт target/max/min и получает bitrate. |
| lhdc-analysis/liblhdcv5.so | /system/lib64/liblhdcv5.so | Основная реализация Savitech LHDC V5: init, encode, target/max/min bitrate index, ABR adjust, получение target/current bitrate, DSP/FFT/filters и другие внутренние алгоритмы. | Высокий приоритет после BT-facing API: реализация target index и ABR. |
| lhdc-analysis/liblhdcBT_enc.so | /system/lib64/liblhdcBT_enc.so | Похожий Bluetooth encoder front-end для legacy LHDC, не V5. Имеет lhdcBT_set_bitrate, max, adjust и get bitrate exports. | Низкий приоритет для текущей ошибки V5; важен лишь для сравнения или если runtime неожиданно выберет legacy codec. |
| lhdc-analysis/liblhdc.so | /system/lib64/liblhdc.so | Большая legacy LHDC encoder implementation; строки указывают на более старый LHDC build, есть legacy/LLAC API. | Низкий приоритет для V5 bitrate issue. |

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

**Проверка бинарников обновлена:** SHA-256, вычисленные непосредственно по четырём ELF-файлам в `lhdc-analysis/`, совпали с хэшами соответствующих библиотек из `lhdc-v5-diag/device.txt`. Для V5 encoder это `e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab`, для V5 core — `63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606`; совпадение также подтверждено для legacy пары. Поэтому исследовательские ELF-образцы в текущем репозитории совпадают с device SHA-256. При этом ELF VA всё равно не равен файловому offset и не равен абсолютному адресу процесса: перед native hook/patch нужно учитывать ELF load bias, ASLR и runtime mapping.

## 5. Runtime paths и точные device hashes

### 5.1. Фактически загруженные библиотеки

Файл lhdc-v5-diag/maps.log содержит process maps com.android.bluetooth (PID в данном capture — 25659). В нём видны:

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

Эти SHA-256 записаны в lhdc-v5-diag/device.txt диагностическим сборщиком. Это хэши фактических файлов по runtime-путям на момент capture; libbluetooth_qti.so здесь уже является активной patched overlay-версией:

| Runtime-файл | SHA-256 устройства |
|---|---|
| /system/lib64/liblhdcv5.so | 63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606 |
| /system/lib64/liblhdcv5BT_enc.so | e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab |
| /system/lib64/liblhdc.so | 3cdc73f296a56864e245dfca8385d2d4f9a21793d05336c754779802b984573a |
| /system/lib64/liblhdcBT_enc.so | 228e9f7393d528917dcdc2d49f7a4ec39571ad53ff486dcfdee78c3b33520692 |
| /system_ext/lib64/libbluetooth_qti.so | 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 |
| /system/lib64/libbluetooth_qti_jni.so | e8e2f844945c30be820b07e3a351164d8d42cdf160045d857d48a79c43c15340 |

Хэш QTI совпадает с известным результатом whitelist-патча. SHA-256 четырёх ELF в `lhdc-analysis/` был независимо пересчитан по содержимому репозитория и совпал с device SHA-256 из `device.txt`; следовательно, эти текущие файлы byte-identical к библиотекам, указанным в диагностическом снимке. Git blob ID (например, `b98a0b4c6fe98d60d1e871032df243724cde24a7`) не является SHA-256 файла. Перед использованием VA для native hook/patch всё равно сверить SHA-256 конкретного извлечённого файла и определить runtime load bias.

## 6. Что показали runtime-логи о native bitrate

### 6.1. Peer capabilities

В lhdc-v5-diag/logcat.txt при разборе LHDC V5 capabilities записано:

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

В корневых логах репозитория ENEIZEM/lhdc зафиксированы разные состояния:

| Файл | Наблюдавшееся состояние |
|---|---|
| after900_bluetooth.txt | active codecSpecific1=0x8003, LOW_256, 256000 bit/s |
| negotiate900_bluetooth.txt | active codecSpecific1=0x8004, LOW_320, 320000 bit/s |
| 900reboot_bluetooth.txt | active codecSpecific1=0x8004, LOW_320, 320000 bit/s |

Это отдельные captures, не одна последовательность и не одно состояние. Не объединять их в утверждение, что активный битрейт был одновременно 256 и 320 кбит/с.

В negotiate900_logcat.txt и 900reboot_logcat.txt также найдены peer max=1000/min=64, ABR/encoder setters и строки LHDC not enabled in offload currently в одном из прежних captures. Это подтверждает программный encoder path для исследуемого теста; глобальный флаг A2DP offload сам по себе не доказывает hardware offload LHDC.

### 6.4. Предупреждение is_support_lhdc5

В новом lhdc-v5-diag/logcat.txt в 22:04:16 появляется is_support_lhdc5: can not support lhdc 5.0, хотя process maps показывает загруженный libbluetooth_qti.so с SHA патченной библиотеки, а затем logcat показывает распознанный LHDC V5 codec config и вызовы V5 encoder.

Пока не установлено, к какому конкретному check/context относится эта ошибка и почему она сосуществует с последующим V5 runtime. Не использовать её отдельно как доказательство, что whitelist patch вообще не сработал. Её нужно исследовать совместно с call site, условиями и тем, кто пишет log tag.

## 7. Что именно проверяли в логах и при каких условиях

### 7.1. Новый passive diagnostic capture

Папка: ENEIZEM/lhdc/lhdc-v5-diag/.

- device.txt: параметры устройства/сборки и SHA-256 библиотек; capture start указан как 2026-12-23 21:59:41.
- maps.log: process maps com.android.bluetooth; в этом файле PID 25659.
- logcat.txt: logcat с A2DP, QTI LHDC V5, encoder и LSPosed событиями; интересующий участок приблизительно 22:04:11–22:09:00.
- modules_2026-12-23T21_59_43.29838.log: runtime/LSPosed диагностический журнал, в том числе scope/process hook startup и запись выбранных настроек.
- status.txt: stop timestamp 2026-12-23 22:09:04.

Это пассивный диагностический capture, создаваемый отдельным Magisk-сборщиком логов. Он содержит одновременно startup/connection activity и несколько изменений codec preference. В документации оставлены только извлечённые обезличенные факты; сырые адреса устройств и полные диагностические дампы сюда не копируются.

### 7.2. Ранее сохранённые captures

В корне ENEIZEM/lhdc:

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

## 8. Приоритетный план native-исследования

1. **Зафиксировать уже подтверждённое совпадение бинарников.** Текущие `lhdc-analysis/liblhdcv5BT_enc.so`, `liblhdcv5.so`, `liblhdcBT_enc.so` и `liblhdc.so` имеют SHA-256, совпадающий с device hashes из `lhdc-v5-diag/device.txt`. При повторном извлечении на телефоне сверить SHA-256 ещё раз, а затем переходить к ABI/signature/load-bias проверке.
2. **Проверить exports и enum mapping на device-identical encoder.** Найти точные exports lhdcv5BT_set_bitrate, lhdcv5BT_set_max_bitrate, lhdcv5BT_get_bitrate, lhdcv5BT_adjust_bitrate, адреса и возможные версии API. Отдельно выяснить, какие значения имеют LOW3, LOW4, HIGH в данной сборке.
3. **Сопоставить вызовы с caller-side QTI.** Исследовать A2DP_VendorAdjustCodecLhdcV5 и A2dpLhdcToHalConfig: откуда они берут request 0x8007, какой max/target index формируют, какие условия могут понижать quality.
4. **Зафиксировать encoder handle lifecycle.** Проследить init → set max/min/target → get bitrate → encode → adjust → stop/free. Не вызывать setter с guessed handle.
5. **Сделать повторяемый instrumentation test.** При одной и той же сессии выбрать 256, 400, 500/560, 900 и Auto; для каждого шага сопоставить Settings request, Java/JNI argument, native target/max setters, active callback, get_bitrate/encoder log, Bluetooth dump и HCI packet cadence.
6. **Только после этого выбирать точку исправления.** Возможны native interception exported C API или systemless patch caller/encoder binary. Обычный Java LSPosed hook не перехватывает C-функции напрямую. Адреса и смещения разрешено использовать только после SHA-совпадения и проверки ELF load bias.
7. **Критерий успеха:** выбранный request, native target, encoder get/current bitrate, active codec callback и фактический медиапоток согласованы. Нельзя подменять callback или UI для изображения несуществующего битрейта.

## 9. Существующие исправления, которые не следует ломать

Основной Magisk-проект имеет три отдельных проверенных изменения:

1. Systemless feature flag: /product/etc/device_features/sweet.xml, support_lhdc=false → true. support_lhdc_offload не добавляется и не меняется.
2. Qualcomm whitelist fix в ARM32/ARM64 /system_ext/lib*/libbluetooth_qti.so; патчер проверяет полный SHA-256 и предназначен только для этой прошивки.
3. QTI A2DP audio-policy routing: удаляется незагружаемый legacy a2dp и дублирующие A2DP output entries, подключается существующая vendor QTI policy.

Текущая конфигурация не включает принудительное изменение Bluetooth offload. Предыдущий эксперимент с persist.bluetooth.a2dp_offload.disabled=true нарушал аудиомаршрут и не решал bitrate issue. Не повторять его как метод исправления LHDC. Не редактировать/переподписывать Settings.apk и не форсировать encoder target вслепую.

## 10. Источники и связанные файлы

- Основной проект Magisk/LSPosed: [Magisk-Module-Fixing-LHDC-on-Xiaomi](https://github.com/ENEIZEM/Magisk-Module-Fixing-LHDC-on-Xiaomi).
- Репозиторий логов и исследовательских ELF: [lhdc](https://github.com/ENEIZEM/lhdc).
- [Runtime LSPosed report](LSPOSED_RUNTIME_DIAGNOSTICS.ru.md).
- [Карта Bluetooth-библиотек и exports](NATIVE_LIBRARY_MAP.ru.md).
- [Выводы по логам с условиями сбора](LOG_FINDINGS.ru.md).
- [Общие технические выводы](RESEARCH.ru.md).
- Settings Smali, переданные для этого исследования: BluetoothLHDCAudioQualityPreferenceController.smali и BluetoothA2dpConfigStore.smali; они приложены отдельно к рабочему исследованию, не являются vendor binary и не заменяют полный Settings.apk.
- Публичный ориентир Savitech/AOSP V5 encoder source изучался только как сравнительный reference; он не доказывает полное совпадение с proprietary Qualcomm build. При расхождении приоритет имеют точный runtime binary и logs этого устройства.
