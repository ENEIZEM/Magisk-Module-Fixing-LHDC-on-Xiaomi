**Языки**: [English](LOG_FINDINGS.md) | [Русский](LOG_FINDINGS.ru.md)

# Выводы из Bluetooth, logcat и LSPosed диагностик

## Источники и условия получения

Ниже сведены результаты Bluetooth dumpsys, logcat, process maps и LSPosed runtime diagnostics, полученные на целевой конфигурации.

### Пассивный диагностический набор

Пассивный диагностический захват включает:

| Файл | Содержимое |
|---|---|
| Метаданные устройства | Конфигурация устройства, время старта и SHA-256 системных библиотек |
| `maps.log` | Снимки `/proc/<PID>/maps` процесса `com.android.bluetooth` |
| Logcat | Android logcat, записанный во время Bluetooth-сессии |
| LSPosed log | Записи LSPosed Framework и диагностических hooks |
| Статус capture | Время остановки сбора |
| Служебное состояние | PID процессов сбора и состояние завершения |

`device.txt` записывает `started=2026-12-23 21:59:41`. `status.txt` записывает `stopped=2026-12-23 22:09:04`. Это примерно 9 минут 23 секунды одного пассивного диагностического сеанса.

В process maps есть снимки в `22:04:09` и `22:04:11`. Между ними в памяти Bluetooth-процесса появились четыре LHDC-библиотеки, перечисленные в [карте нативных библиотек](NATIVE_LIBRARY_MAP.ru.md). Это наблюдение по timestamps в файле, а не предположение о фиксированной задержке после нажатия кнопки.

В LSPosed log есть записи для `com.android.settings` и `com.android.bluetooth`. Они показывают работу диагностических хуков и фактические параметры запроса.

Исходный код сборщика в этом репозитории не хранится; поэтому точный внутренний набор команд автоматического сбора не документирован. Ниже приведены команды для воспроизводимой ручной проверки.

### Команды для ручной проверки процесса и библиотек (Windows CMD)

Получить актуальный PID Bluetooth service:

~~~bat
adb shell ps -A | findstr com.android.bluetooth
~~~

Посмотреть загруженные Bluetooth/LHDC библиотеки (заменить `<PID>` на PID из предыдущей команды):

~~~bat
adb shell su -c "grep libbluetooth_qti /proc/<PID>/maps"
adb shell su -c "grep liblhdcv5BT_enc /proc/<PID>/maps"
adb shell su -c "grep liblhdcv5.so /proc/<PID>/maps"
~~~

Снять SHA-256 файлов непосредственно с устройства:

~~~bat
adb shell su -c "sha256sum /system/lib64/liblhdcv5.so /system/lib64/liblhdcv5BT_enc.so /system/lib64/liblhdc.so /system/lib64/liblhdcBT_enc.so /system_ext/lib64/libbluetooth_qti.so /system/lib64/libbluetooth_qti_jni.so"
~~~

Сохранить текущие Bluetooth, audio-policy и AudioFlinger dumps:

~~~bat
adb shell dumpsys bluetooth_manager > bluetooth_manager.txt
adb shell dumpsys media.audio_policy > audio_policy.txt
adb shell dumpsys media.audio_flinger > audio_flinger.txt
~~~

Для сравнения состояния **примерно через 3 секунды после выбора** фиксированного режима:

~~~bat
timeout /t 3 >nul
adb shell dumpsys bluetooth_manager > bluetooth_manager_after_selection.txt
adb shell dumpsys media.audio_policy > audio_policy_after_selection.txt
adb shell dumpsys media.audio_flinger > audio_flinger_after_selection.txt
~~~

Для отдельного logcat-снимка: очистить буфер до действия, выполнить выбор качества при подключённых наушниках с поддержкой LHDC V5 и включённом воспроизведении, подождать примерно 3 секунды после выбора, затем сохранить logcat:

~~~bat
adb logcat -c
rem Подключить наушники, запустить воспроизведение и выбрать качество в Developer options
timeout /t 3 >nul
adb logcat -d -v threadtime > lhdc_after_selection_logcat.txt
~~~

Это рекомендуемый воспроизводимый ручной протокол для следующих сравнений. Он не заявляется как точная последовательность команд, которой были созданы все старые файлы в корне репозитория.

Для копирования системной библиотеки в рабочую папку перед `adb pull` достаточно root `cp`; `chmod` для этой операции не требуется:

~~~bat
adb shell su -c "cp /system/lib64/liblhdcv5BT_enc.so /data/local/tmp/liblhdcv5BT_enc.so"
adb pull /data/local/tmp/liblhdcv5BT_enc.so liblhdcv5BT_enc.so
~~~

Не публиковать Bluetooth MAC-адреса, сырые btsnoop-дампы с идентификаторами устройств, серийные номера и персональные данные.

## Выводы из более ранних bitrate-снимков

Более ранние Bluetooth и logcat captures относятся к отдельным тестам. Их нельзя объединять в один непрерывный сеанс:

| Артефакт | Что показывает |
|---|---|
| `after900_bluetooth.txt` | После выбора 900 активный `codecSpecific1=0x8003`, режим `LOW_256`, в dump указан bitrate `256000`. |
| `negotiate900_bluetooth.txt` | В отдельном тесте активный `codecSpecific1=0x8004`, режим `LOW_320`, bitrate `320000`. |
| `900reboot_bluetooth.txt` | После другой перезагрузочной проверки снова `0x8004` / `LOW_320` / `320000`. |

Различия `0x8003` и `0x8004` подтверждают, что результаты разных снимков отличались. Они не доказывают, что одна и та же попытка 900 кбит/с последовательно переходила между этими состояниями.

### Peer capability и ABR

В `negotiate900_logcat.txt` и `900reboot_logcat.txt` найдены сообщения vendor LHDC V5 parser:

- peer maximum bitrate: `1000 Kbps`;
- peer minimum bitrate: `64 Kbps`;
- итоговый quality mode: `ABR`;
- `lhdcv5BT_set_max_bitrate: Update Max target bitrate(HIGH)`;
- `lhdcv5BT_set_bitrate: Update target bitrate(LOW4)`.

Максимум 1000 Kbps со стороны peer означает, что в этих снимках advertised peer cap не ограничен 900 Kbps. Это само по себе не доказывает, что фиксированная конфигурация 900 была активирована.

`ABR` — адаптивный режим. Максимальный target и текущий bitrate target — разные настройки: лог отдельно сообщает `HIGH` для max и `LOW4` для текущего target. Точное соответствие внутреннего `LOW4` числовому bitrate в этой vendor-сборке пока не установлено; не приписывать ему 256/400/900 без анализа enum или таблицы в бинарнике.

В `after900_logcat.txt` присутствует сообщение `LHDC not enabled in offload currently`, что согласуется с программным encoder-путём для этой проверки. Не делать вывод о LHDC offload только по общему полю `A2dpOffloadEnabled`.

### Maximum target и текущая цель encoder

В пассивном диагностическом logcat видны два разных состояния encoder:

| Время device log | QTI quality mode | `set_max_bitrate` | `set_bitrate` | Контекст |
|---|---|---|---|---|
| 22:04:16.732 | начальный `ABR` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW4` | Первичная настройка encoder после negotiation |
| 22:05:07.928 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | QTI native quality configuration |
| 22:06:12.296 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Совпадает по времени с LSPosed-запросом 900, который дошёл как `0x8007` |
| 22:09:00.438 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Повторный запрос 900 в LSPosed-журнале |

Это центральный диагностический факт: max cap `HIGH` не означает, что текущий target также установлен в `HIGH`. Для последующих конфигураций 900 QTI выбирает `HIGH (900 Kbps)` как quality/cap mode, но вызывает target setter с `LOW3`; active codec event после запроса всё ещё сообщает `codecSpecific1=0x8003`. Внутреннее числовое значение `LOW3` для этой версии firmware пока не установлено. Более ранний `LOW4` в строке 22:04:16 относится к первоначальному ABR-состоянию и не должен смешиваться с `LOW3` из последующих попыток 900.

## Наблюдения из пассивного диагностического набора

### Динамическая загрузка encoder-библиотек

В process maps:

- `22:04:09`: PID `25659` — отображаются `libbluetooth_qti.so`, JNI и QTI Bluetooth Audio interface libraries; отдельные `liblhdc*` ещё не видны.
- `22:04:11`: тот же PID — отображаются `/system/lib64/liblhdcv5.so`, `/system/lib64/liblhdcv5BT_enc.so`, `/system/lib64/liblhdc.so` и `/system/lib64/liblhdcBT_enc.so`.

Вывод: эти библиотеки динамически подгружаются во время Bluetooth codec session/инициализации. При поиске в `/proc/<PID>/maps` важно делать проверку после запуска Bluetooth-сессии, а не только сразу после старта процесса.

### Peer max/min и quality mode

В logcat около `22:04:16` видны строки:

- `peer Max Bit Rate ... = 1000Kbps`;
- `peer Min Bit Rate ... = 64Kbps`;
- `final quality mode(0x08) = ABR`;
- capability parse включает 48 kHz, 24-bit и stereo варианты.

Это указывает на объявленный верхний предел peer в 1 Mbit/s и adaptive quality mode в данном участке negotiation. Peer-reported 1 Mbit/s cap не объясняет сам по себе возврат к `0x8003`.

### Сообщение support/whitelist

В том же `logcat.txt` около `22:04:16` повторяется:

`is_support_lhdc5: can not support lhdc 5.0`

При этом Метаданные capture подтверждают SHA-256 загруженной/ожидаемой ARM64 QTI-библиотеки `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`, совпадающий с пропатченным бинарником. Это нужно расследовать как отдельное расхождение: установить, какая функция печатает строку и совпадает ли её predicate с проверкой, исправленной whitelist-патчем. Не делать поспешный вывод, что известный patch не загружен, и не считать, что сообщение обязательно связано с выбранным bitrate.

### Повторный runtime-тест LSPosed mapping

LSPosed runtime log содержит записи:

- около `22:05:08`: Auto преобразован в `0x8009`; active state остаётся `0x8003`;
- около `22:06:12`: выбор 900 преобразован `0x8003 -> 0x8007`; значение проходит через `BluetoothA2dp`, `A2dpService`, `A2dpCodecConfig` и `A2dpNativeInterface`; native-interface wrapper возвращает `true`;
- после этого `A2dpStateMachine.processCodecConfigEvent` получает `codecSpecific1=0x8003`;
- около `22:09:00`: повторный запрос 900 опять доходит как `0x8007`, `A2dpNativeInterface` снова возвращает `true`, а входящее active event остаётся `0x8003`.

В `A2dpCodecConfig` запрос `0x8007` обозначен как `isSelectable=true`. Это не означает, что он стал активной конфигурацией. Журнал локализует нерешённую часть ниже Java-side mapping, но не указывает, какой именно native branch вернул `0x8003`.

## Итоговая интерпретация

Подтверждено:

- Settings/LSPosed mapping отправляет правильный запрос `0x8007` для строки 900.
- Java Bluetooth service и JNI path видят `0x8007`; native interface сообщает `true`.
- Active codec event после этого всё ещё сообщает `0x8003`.
- Peer parser в отдельных снимках сообщает max 1000 Kbps и min 64 Kbps.
- Vendor encoder работает в adaptive ABR в части логов; его max target и текущий target управляются отдельно.
- Encoder libraries действительно загружены и экспортируют отдельные V5 bitrate APIs.
- Диагностический набор содержит сообщение `is_support_lhdc5: can not support lhdc 5.0`, требующее локализации по call site.

Не доказано:

- что peer отверг фиксированный запрос 900;
- что `A2dpNativeInterface` `true` означает смену active encoder rate;
- что внутренний `LOW4` эквивалентен конкретному numeric bitrate;
- что проблема находится в HCI HAL или HIDL wrappers;
- что достаточно изменить только maximum bitrate.

## Ограничения имеющихся данных

В текущих captures нет одновременной записи аргументов и return values native setter-функций, действительного encoder handle и результата `lhdcv5BT_get_bitrate` для того же момента, когда активная конфигурация меняется на `0x8003`. Также не восстановлен полный native call graph от `A2dpNativeInterface` до `A2DP_VendorAdjustCodecLhdcV5` и encoder API. Поэтому точный branch, формирующий `LOW3`, пока не установлен.

См. [карту нативных библиотек](NATIVE_LIBRARY_MAP.ru.md).

## Актуализация 23.12.2026: новый live Bluetooth dump

Получен новый вывод dumpsys bluetooth_manager. Он подтверждает не только поле codecSpecific1, но и отдельное состояние LHDC V5 encoder:

- Current Codec: LHDC V5; воспроизведение активно.
- Активный mCodecSpecific1 = 32771 = 0x8003; конфигурация 48 kHz / 24 bit / stereo; Priority = 1000000.
- A2DP LHDC V5 State: quality mode LOW_256; поле transmission bitrate содержит 256000; очередь encoder = 0. В данном представлении значение 256000 соответствует 256 kbit/s, несмотря на подпись поля “Kbps”.
- История A2DP показывает 0x8004 в 23:57:54.243 и 23:57:55.160, затем 0x8003 с 23:59:00.873 и далее до 23:59:48.491. Это смена конфигурации в рамках одного нового dump, а не смесь разных файлов.
- Следовательно, для исследованной прошивки при 48 kHz новый live capture напрямую связывает активный 0x8003 с LOW_256 / 256 kbit/s. Старые отдельные captures связывают 0x8004 с LOW_320 / 320 kbit/s. Это соответствие подтверждено для конкретной конфигурации/сборки; не переносить автоматически на иные версии encoder или sample rate.

В старом logcat capture при запросе 900 QTI логировал set_bitrate(LOW3), а затем active config 0x8003. Новый dumpsys является отдельным сеансом, поэтому связь LOW3 → 0x8003 → LOW_256 / 256 kbit/s подтверждается сопоставлением двух независимых captures, а не одним синхронным трассированием всех вызовов.

### Дополнительные счётчики нового dump

- PCM reads: 19720 expected / 19719 actual.
- PCM bytes: 28396800 expected / 28395360 actual, разница 1440 bytes.
- A2DP TxQueue: flushed/dropped/dropouts = 0 / 0 / 0; underflow count = 1, underflow bytes = 1440.
- Encoder packet counter отображает expected/dropped = 0 / 2266. Его семантика здесь не установлена; не считать 2266 потерянными пакетами, поскольку отдельные TxQueue dropped/dropouts равны нулю.
- A2dpOffloadEnabled=true сам по себе не доказывает, что именно LHDC V5 работает через hardware offload.

### Проверка библиотек и ошибка команды maps

Пользователь получил PID 19024 и SHA-256:

| Runtime-файл | SHA-256 |
|---|---|
| /system_ext/lib64/libbluetooth_qti.so | 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 |
| /system/lib64/liblhdcv5BT_enc.so | e363775536dbc8835e119dd64d3307fc88864ae4b84314169f774ce21817f1ab |
| /system/lib64/liblhdcv5.so | 63de1d0f3a1ed2dd74c70ba499871d1f6ec6514af4b875b0ef6e9d6cfcd72606 |

Хэши совпадают с ранее исследованными device metadata / ELF copies. Команда чтения maps завершилась с /proc//maps, потому что переменная PID внутри переданной команды оказалась пустой. Сам PID был получен отдельно; это ошибка формы команды, а не доказательство отсутствия библиотек в процессе.

Для Windows CMD использовать два шага: сначала получить PID, затем подставить его буквальное значение в следующий вызов:

~~~bat
adb shell su -c "pidof com.android.bluetooth"
adb shell su -c "grep -E 'libbluetooth_qti|liblhdcv5BT_enc|liblhdcv5.so' /proc/19024/maps"
~~~

При следующем запуске процесса обновить PID перед выполнением второй команды. Для проверки только состояния кодека можно использовать:

~~~bat
adb shell dumpsys bluetooth_manager > lhdc_bluetooth_dump.txt
findstr /i /c:"Current Codec:" /c:"LHDC quality mode" /c:"LHDC transmission bitrate" lhdc_bluetooth_dump.txt
~~~

Подробный обезличенный разбор можно воспроизвести инструментом [tools/inspect_bt_dump.py](../tools/inspect_bt_dump.py). Необработанный пользовательский dump не включён в публичный репозиторий: он содержит Bluetooth-адреса, имя устройства и BTSnoop payload.

### BTSnoop summary

В dump присутствует BTSNOOP_LOG_SUMMARY: base64 payload декодируется в 247193 bytes; zlib stream начинается со смещения 9; распакованный размер — 262133 bytes. SHA-256 распакованного payload: ee5329c1453c6d44190e8944ac0b91e8b24b96b85fe65c4332344a87c9f54273. Его внутренний бинарный schema не восстановлен, поэтому это только описание compression envelope и hash, а не анализ HCI packets.

## Ограничения исходного passive diagnostic module

Ранее проверенный lhdc_v5_diag_module v0.1.0 — пассивный collector: он собирает device/build metadata, process maps и выбранные logcat tags; он не подменяет encoder exports и не записывает аргументы/return values lhdcv5BT_* вызовов. Поэтому отсутствие в его capture параметров handle, setter arguments или результатов get_bitrate не означает, что соответствующие функции не вызывались. Для этого нужны отдельная runtime instrumentation или доступный штатный diagnostics/dumpsys getter. Collector не изменяет настройки Bluetooth и encoder.
## Новый capture от 24.12.2026: активный кодек и logcat

Новые файлы lhdc_900_dump.txt и lhdc_900_logcat.txt анализировались как одна тестовая пара, но интервалы файлов не полностью совпадают: logcat начинается в 12-24 00:22:23.693, тогда как в истории Bluetooth есть более ранние события. Поэтому logcat не покрывает весь путь выбора, который привёл к более ранним конфигурациям.

### Что подтверждает dumpsys

- Current Codec: LHDC V5; активная конфигурация — 48 kHz / 24 bit / stereo.
- Во всех сохранённых событиях mCodecConfig для LHDC V5 активное mCodecSpecific1 равно 32771 (0x8003). В событиях около 00:21:32–00:23:15 оно также остаётся 0x8003.
- При этом в mCodecsLocalCapabilities и mCodecsSelectableCapabilities поле mCodecSpecific1 равно 32772 (0x8004). Это объявленная локальная/выбираемая capability, а не активная конфигурация. Нельзя трактовать 0x8004 из selectable capabilities как работающий битрейт.
- Отдельный encoder state подтверждает LOW_256, transmission bitrate 256000 (256 kbit/s), сохранённая очередь = 0.
- PCM read counts: 97730 / 97729; PCM bytes: 140731200 / 140729760 (разница 1440 bytes).
- A2DP TxQueue: flushed/dropped/dropouts = 0 / 0 / 0; underflow = 1, bytes = 1440.
- Счётчик encoder Packet counts (expected/dropped) = 0 / 16821 имеет неустановленную семантику. Не интерпретировать его как 16821 потерянный пакет и не смешивать с отдельными TxQueue drop counters.

Таким образом, этот снимок снова подтверждает фактический encoder state 256 kbit/s, а не 900 kbit/s. Само наличие 0x8004 в списке доступных конфигураций не означает, что он стал активным.

### Что добавил logcat

Период logcat: 12-24 00:22:23.693 — 12-24 00:24:16.120, около 192380 строк.

Подсчитаны:
- LHDC not enabled in offload currently: 2115;
- a2dp_lhdcv5_read_feeding: 8460;
- a2dp_lhdcV5_encode_frames: 25422;
- Output frames(4) encoded pkt len(648): 2115;
- samples queued is not enough: 6345, с промежуточными буферами (1920,7680), (3840,7680) и (5760,7680).

Это подтверждает активность программного LHDC V5 encoder path в данном временном окне; глобальное A2dpOffloadEnabled=true в dumpsys само по себе не доказывает, что LHDC V5 был offloaded. Сообщения о недостаточном количестве queued samples нужно рассматривать в контексте накопления четырёх кадров: рядом есть успешные записи Output frames(4) ..., а TxQueue drop/dropout counters равны нулю. По этим строкам нельзя заключить, что было 6345 аудиосбоев или что они вызваны битрейтом.

В этом logcat не найдено строк lhdcv5BT_set_bitrate, set_max_bitrate, set_min_bitrate, get_bitrate, LOW3, LOW4, LOW_256 или LOW_320. Это ограничение именно данного logcat-снимка: отсутствие диагностической строки не доказывает, что соответствующая native-функция не вызывалась. Лог начинается после более ранних событий выбора и не фиксирует аргументы/результаты native setter/getter.

### Вывод по пассивному capture

Этот logcat подтверждает software LHDC V5 encoder path, но не содержит native setter/getter arguments. Следующий уровень instrumentation был выполнен отдельно: Frida tracing проследил конфигурационный объект и clamp в QTI normalization, а временный in-memory patch показал, что corrected lookup пропускает target index 7. Эти результаты описаны ниже и в [карте native-библиотек](NATIVE_LIBRARY_MAP.ru.md).

## Runtime result: QTI zero-limit normalization

### Frida setter trace после исправления

На ARM64 `libbluetooth_qti.so` с уже применённым whitelist-патчем Frida script `tools/frida/lhdc_qti_zero_limit_runtime_test.js`:

1. Проверил исходные байты всех восьми инструкций normalization.
2. Записал восемь замен в память загруженного QTI image через `Memory.patchCode`.
3. Прочитал обратно все восемь инструкций и подтвердил их соответствие.
4. Установил hooks на V5 encoder setter functions.

При выборе 900 во время воспроизведения hooks зафиксировали:

| API | Index | Return status |
|---|---:|---:|
| `lhdcv5BT_set_max_bitrate` | 7 | 0 |
| `lhdcv5BT_set_min_bitrate` | 0 | 0 |
| `lhdcv5BT_set_bitrate` | 7 | 0 |

Это отличается от прежнего passive logcat, где QTI передавал max HIGH, но target LOW3. После correction target setter получил index 7.

### Независимый dumpsys-снимок в той же тестовой конфигурации

В отдельном `dumpsys bluetooth_manager` после выбора 900 зафиксировано:

- `Current Codec: LHDC V5`;
- `mCodecSpecific1=32775 (0x8007)`;
- `mIsPlaying: true`;
- `LHDC quality mode: HIGH_900`;
- `LHDC transmission bitrate: 900000`.

A2DP history содержит следующие связанные события:

| Событие | Время |
|---|---:|
| Codec config changed to 0x8007 | 12:58:08.298 |
| Audio state STOPPED | 12:58:08.554 |
| Audio state STARTED | 12:58:09.433 |

Пауза между STOPPED и STARTED — около 879 ms. Это согласуется с краткой перенастройкой/перезапуском аудиопотока, но точная причина паузы не установлена.

### Что доказывает результат

В этой runtime-сессии совпали три независимых наблюдения: native encoder target setter получил index 7 со status 0; Android active codec config стала `0x8007`; QTI status сообщил `HIGH_900 / 900000`. Следовательно, исправленная QTI normalization больше не clamp'ит запрос 900 к `0x8003`.

Frida patch изменил только память процесса Bluetooth. Он не менял файл на диске или Android-раздел; перезапуск `com.android.bluetooth` или reboot возвращает исходный код. Этот test выполнялся на уже whitelist-patched QTI library. Сравнение stock/patched файлов показало, что восемь исходных instruction bytes совпадают, но stock runtime вариант не тестировался.

**Ограничения:** независимого post-patch HCI/RTP packet-rate measurement в этой сессии нет; `lhdcv5BT_get_bitrate` не был hooked в той же session; режим 1 Мбит/с не проверялся. Поэтому значение 900000 — согласованный QTI-reported bitrate state и активная codec configuration, а не независимое измерение фактической скорости медиапотока.

### Ошибка команды /proc/19024/maps в Windows CMD

Сообщения /system/bin/sh: liblhdcv5BT_enc: inaccessible or not found и /system/bin/sh: liblhdcv5.so: inaccessible or not found вызваны тем, что символ | из grep -E 'a|b|c' интерпретировался как shell pipeline после прохождения Windows CMD → adb → su -c. Это не означает, что библиотек нет или что процесс завис именно из-за отсутствующей библиотеки.

Надёжно выполнять три простые команды без | внутри удалённой shell-команды:

~~~bat
adb shell su -c "grep libbluetooth_qti /proc/19024/maps"
adb shell su -c "grep liblhdcv5BT_enc /proc/19024/maps"
adb shell su -c "grep liblhdcv5.so /proc/19024/maps"
~~~

Или передать весь вывод maps в Windows findstr:

~~~bat
adb shell su -c "cat /proc/19024/maps" | findstr /i "libbluetooth_qti liblhdcv5BT_enc liblhdcv5.so"
~~~

PID нужно обновлять после перезапуска Bluetooth-процесса. Не публиковать сырой maps/logcat без удаления идентификаторов устройств.

