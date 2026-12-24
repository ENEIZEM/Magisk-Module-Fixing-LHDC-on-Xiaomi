**Языки**: [English](README.md) | [Русский](README.ru.md)

# Инструменты анализа native LHDC

Инструменты разделены на статический/read-only анализ, read-only Frida-трассировки и один отдельный временный runtime-тест, который намеренно изменяет код в памяти процесса. Ни один инструмент не распространяет и не заменяет проприетарные vendor binaries.

## Статический анализ и анализ dump

- inspect_bt_dump.py: анализирует сводку dumpsys bluetooth_manager; извлекает активные поля кодека, LHDC quality/bitrate, выбранные A2DP queue-счётчики и историю codec config. Не выводит Bluetooth-адреса и имена устройств.
- inspect_elf.py: читает ELF sections, symbols, строки и relocation symbols; различает ELF virtual address и file offset.
- extract_elf_tables.py: извлекает uint32 lookup-массивы из известных ELF symbols, включая backend bitrate tables.
- inspect_lhdc_logcat.py: суммирует LHDC setter/getter, encoder и offload-сообщения без вывода сырых строк и идентификаторов.

Python-утилиты запускаются с локальной копией точного device capture или ELF. Перед интерпретацией build-specific offsets проверяйте SHA-256. Проприетарные бинарники и необработанные captures в репозитории не хранятся.

## Frida-скрипты: read-only instrumentation

Все смещения QTI-трассировок относятся к проверенной ARM64-сборке libbluetooth_qti.so с SHA-256 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14, если скрипт явно не нацелен на exports encoder-библиотеки. Эти скрипты подключаются к runtime-коду и не изменяют аргументы, return values, память или файлы целевого процесса.

| Скрипт | Назначение и полученный результат |
|---|---|
| [lhdc_settings_preference_trace.js](frida/lhdc_settings_preference_trace.js) | Read-only трассировка диалога LHDC в настройках разработчика Xiaomi: перечисляет методы/поля ConfigStore и controller, записывает выбор/чтение preference и вызовы provider сохранения модуля. |
| [lhdc_v5_trace.js](frida/lhdc_v5_trace.js) | Напрямую перехватывает exports V5 encoder: set target/max/min, get bitrate и ABR adjustment. Это обходит зависимость от QTI PLT, где адреса функций могут разрешаться через dlopen/dlsym. |
| [lhdc_qti_config_trace.js](frida/lhdc_qti_config_trace.js) | Отслеживает QTI parser callback, разбор codec info, чтение P7/quality word и выбранное состояние bitrate в QTI. |
| [lhdc_qti_setter_trace.js](frida/lhdc_qti_setter_trace.js) | Облегчённая трассировка config-copy setter и parser callback; фиксирует входную конфигурацию, object+0xc8, vtable и caller. |
| [lhdc_qti_lifecycle_trace.js](frida/lhdc_qti_lifecycle_trace.js) | Расширяет трассировку объекта: constructor, config-copy setter, raw getter и vtable slots. Помогает различить active, user и secondary config. |
| [lhdc_qti_source_trace.js](frida/lhdc_qti_source_trace.js) | Отслеживает QTI config getters и источник P7/bitrate word в parser, отделяя сохранённую конфигурацию от значения, разобранного из peer capabilities. |
| [lhdc_qti_user_config_trace.js](frida/lhdc_qti_user_config_trace.js) | Прослеживает путь пользовательского запроса через QTI config objects, включая сохранённое значение object+0x1c8 и encoder-config callback. |
| [lhdc_qti_mutation_trace.js](frida/lhdc_qti_mutation_trace.js) | Наблюдает разбор peer codec info и точки, в которых обновляются копии user/active configuration. |
| [lhdc_qti_normalize_trace.js](frida/lhdc_qti_normalize_trace.js) | Наблюдает вход normalization, обе max/min clamp-ветви, записи и копирование результата. Именно он помог обнаружить несовпадение внутреннего quality index (+4) со старым lookup thresholds. |

## Frida-скрипт: временный in-memory patch

[lhdc_qti_zero_limit_runtime_test.js](frida/lhdc_qti_zero_limit_runtime_test.js) — единственный скрипт в этой папке, который намеренно изменяет целевой код.

- Требует ARM64 Bluetooth process и ожидаемый размер QTI-модуля.
- До записи проверяет все восемь исходных instruction words. Смешанное состояние старых/новых байтов или любая неожиданная последовательность приводят к отказу.
- Использует Memory.patchCode, изменяя только загруженный image процесса, затем проверяет все восемь замен.
- Подключает hooks к lhdcv5BT_set_max_bitrate, lhdcv5BT_set_min_bitrate и lhdcv5BT_set_bitrate, записывая индексы и return status.
- Не записывает библиотеку на диск и не меняет разделы Android. Перезапуск com.android.bluetooth или reboot возвращает исходный код в памяти.

В проверенном тесте native setters получили max=7, min=0 и target=7; каждый вызов вернул status 0. Отдельный снимок dumpsys bluetooth_manager затем сообщил активный codecSpecific1=0x8007 и QTI HIGH_900 / 900000.

## Воспроизводимость и безопасность

QTI offsets зависят от сборки. Перед подключением проверяйте устройство/ROM, архитектуру процесса, mapping библиотеки и ожидаемый SHA-256. Не применяйте эти смещения к другой библиотеке. Runtime patch script проверяет архитектуру процесса, размер модуля и все восемь instruction byte sequences, но не вычисляет полный SHA-256 загруженного image.

Эксперимент с памятью процесса через Frida не является постоянным патчем и не равен интеграции исправления в LSPosed APK или Magisk-модуль. Текущий LSPosed APK пока не содержит native helper для этой правки.
