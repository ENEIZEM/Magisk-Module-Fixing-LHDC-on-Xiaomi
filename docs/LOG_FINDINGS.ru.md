**Языки**: [English](LOG_FINDINGS.md) | [Русский](LOG_FINDINGS.ru.md)

# Выводы из Bluetooth, logcat и LSPosed диагностик

## Источники и условия получения

Исследовательские артефакты находятся в приватном репозитории [ENEIZEM/lhdc](https://github.com/ENEIZEM/lhdc).

### Пассивный диагностический снимок 23.12.2026

Каталог `lhdc-v5-diag/` содержит результат passive diagnostic capture, сформированного диагностическим Magisk-модулем:

| Файл | Содержимое |
|---|---|
| `device.txt` | Конфигурация устройства, время старта и SHA-256 системных библиотек |
| `maps.log` | Временные снимки `/proc/<PID>/maps` процесса `com.android.bluetooth` |
| `logcat.txt` | Android logcat, записанный во время Bluetooth-сессии |
| `modules_2026-12-23T21_59_43.29838.log` | LSPosed Framework / hook logs; это не вывод `magisk --list modules` |
| `status.txt` | Время остановки сбора |
| `logcat.pid`, `monitor.pid`, `STOP` | Служебные файлы диагностического сбора |

`device.txt` записывает `started=2026-12-23 21:59:41`. `status.txt` записывает `stopped=2026-12-23 22:09:04`. Это примерно 9 минут 23 секунды одного пассивного диагностического сеанса.

В `maps.log` есть снимки в `22:04:09` и `22:04:11`. Между ними в памяти Bluetooth-процесса появились четыре LHDC-библиотеки, перечисленные в [карте нативных библиотек](NATIVE_LIBRARY_MAP.ru.md). Это наблюдение по timestamps в файле, а не предположение о фиксированной задержке после нажатия кнопки.

В `modules_...log` есть LSPosed-записи для `com.android.settings` и `com.android.bluetooth`. Они показывают работу диагностических хуков и фактические параметры запроса.

Исходный код самого collector-модуля в этом каталоге не хранится. Поэтому здесь не приписывается автоматическому сборщику команда, которую нельзя подтвердить по артефактам. Ниже отдельно приведены команды для воспроизводимой ручной проверки.

### Команды для ручной проверки процесса и библиотек (Windows CMD)

Получить актуальный PID Bluetooth service:

~~~bat
adb shell ps -A | findstr com.android.bluetooth
~~~

Посмотреть загруженные Bluetooth/LHDC библиотеки (заменить `<PID>` на PID из предыдущей команды):

~~~bat
adb shell su -c "grep -E 'liblhdc|libbluetooth_qti|bluetooth_audio' /proc/<PID>/maps"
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

Файлы в корне `ENEIZEM/lhdc` относятся к отдельным тестам. Их нельзя объединять в один непрерывный сеанс:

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

### Важное уточнение: max target и текущий target в новом capture

В новом `lhdc-v5-diag/logcat.txt` видны два разных состояния encoder:

| Время device log | QTI quality mode | `set_max_bitrate` | `set_bitrate` | Контекст |
|---|---|---|---|---|
| 22:04:16.732 | начальный `ABR` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW4` | Первичная настройка encoder после negotiation |
| 22:05:07.928 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | QTI native quality configuration |
| 22:06:12.296 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Совпадает по времени с LSPosed-запросом 900, который дошёл как `0x8007` |
| 22:09:00.438 | `HIGH (900 Kbps)` | `LHDCV5_QUALITY_HIGH` | `LHDCV5_QUALITY_LOW3` | Повторный запрос 900 в LSPosed-журнале |

Это центральный диагностический факт: max cap `HIGH` не означает, что текущий target также установлен в `HIGH`. Для последующих конфигураций 900 QTI выбирает `HIGH (900 Kbps)` как quality/cap mode, но вызывает target setter с `LOW3`; active codec event после запроса всё ещё сообщает `codecSpecific1=0x8003`. Внутреннее числовое значение `LOW3` для этой версии firmware пока не установлено. Более ранний `LOW4` в строке 22:04:16 относится к первоначальному ABR-состоянию и не должен смешиваться с `LOW3` из последующих попыток 900.

## Что показывает новый снимок 23.12.2026

### 1. Динамическая загрузка encoder-библиотек

В `maps.log`:

- `22:04:09`: PID `25659` — отображаются `libbluetooth_qti.so`, JNI и QTI Bluetooth Audio interface libraries; отдельные `liblhdc*` ещё не видны.
- `22:04:11`: тот же PID — отображаются `/system/lib64/liblhdcv5.so`, `/system/lib64/liblhdcv5BT_enc.so`, `/system/lib64/liblhdc.so` и `/system/lib64/liblhdcBT_enc.so`.

Вывод: эти библиотеки динамически подгружаются во время Bluetooth codec session/инициализации. При поиске в `/proc/<PID>/maps` важно делать проверку после запуска Bluetooth-сессии, а не только сразу после старта процесса.

### 2. Peer max/min и quality mode

В `logcat.txt` около `22:04:16` видны строки:

- `peer Max Bit Rate ... = 1000Kbps`;
- `peer Min Bit Rate ... = 64Kbps`;
- `final quality mode(0x08) = ABR`;
- capability parse включает 48 kHz, 24-bit и stereo варианты.

Это указывает на объявленный верхний предел peer в 1 Mbit/s и adaptive quality mode в данном участке negotiation. Peer-reported 1 Mbit/s cap не объясняет сам по себе возврат к `0x8003`.

### 3. Противоречивое сообщение support/whitelist

В том же `logcat.txt` около `22:04:16` повторяется:

`is_support_lhdc5: can not support lhdc 5.0`

При этом `device.txt` подтверждает SHA-256 загруженной/ожидаемой ARM64 QTI-библиотеки `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14`, совпадающий с пропатченным бинарником. Это нужно расследовать как отдельное расхождение: установить, какая функция печатает строку и совпадает ли её predicate с проверкой, исправленной whitelist-патчем. Не делать поспешный вывод, что известный patch не загружен, и не считать, что сообщение обязательно связано с выбранным bitrate.

### 4. Повторный runtime-тест LSPosed mapping

`modules_2026-12-23T21_59_43.29838.log` содержит записи:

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
- Новый диагностический снимок содержит сообщение `is_support_lhdc5: can not support lhdc 5.0`, требующее локализации по call site.

Не доказано:

- что peer отверг фиксированный запрос 900;
- что `A2dpNativeInterface` `true` означает смену active encoder rate;
- что внутренний `LOW4` эквивалентен конкретному numeric bitrate;
- что проблема находится в HCI HAL или HIDL wrappers;
- что достаточно изменить только maximum bitrate.

## Следующий набор данных с наибольшей ценностью

Нужно связать одну и ту же попытку выбора 900 с native setter calls:

1. Наблюдать `lhdcv5BT_set_bitrate`, `lhdcv5BT_set_max_bitrate`, `lhdcv5BT_set_min_bitrate`, `lhdcv5BT_adjust_bitrate` и `lhdcv5BT_get_bitrate`.
2. Записать параметры, valid handle, return value и timestamps.
3. Сопоставить их с `A2DP_VendorAdjustCodecLhdcV5`, `A2dpLhdcToHalConfig` и входящим `codecSpecific1`.
4. Сравнить 256 и 900 при одинаковой последовательности подключения/воспроизведения.

См. [карту нативных библиотек](NATIVE_LIBRARY_MAP.ru.md).
