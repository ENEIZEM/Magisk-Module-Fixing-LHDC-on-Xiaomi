**Языки**: [English](README.md) | [Русский](README.ru.md)

# LHDC V5 на Xiaomi Redmi Note 12 Pro 4G (sweet)

Репозиторий содержит два отдельных компонента с разными задачами: базовое включение LHDC V5 через Magisk и исправление выбора качества через LSPosed. Они не объединены в один ZIP и устанавливаются отдельно.

## 1. Magisk ZIP — базовая поддержка LHDC V5

Основной Magisk-модуль исправляет три независимые проблемы системной интеграции:

1. **Xiaomi feature flag:** systemless-меняет support_lhdc=false на true в /product/etc/device_features/sweet.xml. support_lhdc_offload не добавляется и не меняется.
2. **Qualcomm whitelist:** исправляет проверку поддержки LHDC V5 в ARM32- и ARM64 libbluetooth_qti.so.
3. **QTI A2DP audio policy:** удаляет неработающий legacy-маршрут a2dp и дублирующие A2DP-записи, подключая существующую vendor QTI policy.

Библиотеки не подменяются произвольным заранее подготовленным файлом. Установщик находит библиотеку на устройстве, проверяет полный SHA-256, применяет известный патч по фиксированному смещению только к точному исходному бинарнику и затем проверяет итоговый SHA-256. Уже пропатченный ожидаемый бинарник принимается как готовый результат; неизвестные сборки отклоняются.

Этот компонент включает сам LHDC V5 software path, но не исправляет Java mapping в меню и не содержит нового zero-limit bitrate-патча.

### Совместимость

Проверено только на:

- Xiaomi Redmi Note 12 Pro 4G, модель 2209116AG, codename sweet;
- Qualcomm SM7150 / board sm6150;
- Android 13 / SDK 33;
- HyperOS V816.0.34.0.THGMIXM.

Не переносите бинарные смещения на другую прошивку без отдельного анализа.

### Установка и откат

1. Установите LHDC_Xiaomi_Sweet.zip через Magisk.
2. Перезагрузите телефон.
3. Для отката отключите этот Magisk-модуль и перезагрузите устройство.

Модуль не записывает данные напрямую в vendor-раздел, не меняет VINTF, не добавляет энкодер и не меняет Bluetooth offload properties. Не устанавливайте одновременно другие модификации той же QTI audio policy.

## 2. LSPosed APK — Settings mapping и native bitrate correction

LSPosed APK — отдельный Android-модуль. Он не включён в Magisk ZIP и вручную активируется в LSPosed Manager.

### Функция 1: преобразование настроек LHDC V5

OEM Settings использует позицию строки меню как quality index. Для этой прошивки правильная таблица:

| Строка меню | Индекс LHDC | codecSpecific1 |
|---|---:|---:|
| 256 кбит/с | 3 | 0x8003 |
| 400 кбит/с | 5 | 0x8005 |
| 500/560 кбит/с | 6 | 0x8006 |
| 900 кбит/с | 7 | 0x8007 |
| Auto | 9 | 0x8009 |

Прямое преобразование Settings → Bluetooth подтверждено runtime-трассировкой. Обратная функция для отображения текущей строки присутствует в исходном коде, но reader-hook в OEM Settings этой прошивки пока не найден. Поэтому прямое исправление и визуальное readback — части одной задачи mapping, а не два отдельно подтверждённых исправления.

### Функция 2: исправление native QTI zero-limit normalization

В peer capabilities LHDC V5 нулевые поля P7 означают отсутствие верхнего и нижнего ограничения. В этой QTI-сборке таблицы нормализации сравнивали внутренний quality index со смещёнными на четыре значения, из-за чего запрос 900 кбит/с ограничивался до 256 кбит/с.

Временный Frida runtime-тест изменил восемь ARM64-инструкций уже загруженной libbluetooth_qti.so. После выбора 900 native setter-вызовы получили max=7, min=0 и target=7; активная конфигурация стала 0x8007, а QTI state сообщил HIGH_900 / 900000.

**Статус native-интеграции:** APK LSPosed `0.4.0-native` теперь содержит ARM64 native helper. Он использует LSPosed Native Hook API и применяет коррекцию QTI из восьми инструкций только после проверки размера файла библиотеки, полного SHA-256 из списка допустимых, размера отображённого ELF и каждого исходного слова инструкции. CI-тесты и упаковка APK завершились успешно. Новый helper ещё не запускался на телефоне; его runtime-срабатывание и итоговый битрейт медиапотока пока не подтверждены. Патч меняет только память текущего процесса Bluetooth и исчезает после его перезапуска.

Для полной работы LHDC V5 по-прежнему требуется базовая системная интеграция из Magisk-компонента. LSPosed не заменяет feature flag, whitelist и QTI audio-policy routing.

### Проверка результата и ограничения

Последний runtime-снимок после Frida in-memory patch показывает:

- Current Codec: LHDC V5;
- mCodecSpecific1=32775 (0x8007);
- mIsPlaying: true;
- LHDC quality mode: HIGH_900;
- LHDC transmission bitrate: 900000.

Это согласованное подтверждение активной конфигурации и QTI-reported encoder state. Независимое измерение фактической скорости RTP/HCI-медиапотока после этой правки ещё не выполнено. Режим 1 Мбит/с также не тестировался. Подробности и ограничения приведены в [native bitrate report](docs/NATIVE_BITRATE_INVESTIGATION.ru.md) и [log findings](docs/LOG_FINDINGS.ru.md).

## Документация разработчика

- [Технические выводы](docs/RESEARCH.ru.md)
- [Заметки разработчика и сборка Magisk](docs/DEVELOPER.ru.md)
- [Runtime-диагностика LSPosed](docs/LSPOSED_RUNTIME_DIAGNOSTICS.ru.md)
- [Исследование native bitrate](docs/NATIVE_BITRATE_INVESTIGATION.ru.md)
- [Карта Bluetooth-библиотек](docs/NATIVE_LIBRARY_MAP.ru.md)
- [Bluetooth/logcat findings](docs/LOG_FINDINGS.ru.md)
- [Инструменты анализа](tools/README.ru.md)
- [README LSPosed APK](lsposed-module/README.ru.md)

Проприетарные vendor binaries и необработанные Bluetooth/HCI captures не распространяются. В runtime-тестах используются наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке.

## Связь и поддержка

[Telegram: @ENEIZEM](https://t.me/ENEIZEM) · [Поддержать проект](https://www.donationalerts.com/r/eneizem)

**Авторы проекта:** ENEIZEM & OpenAI ChatGPT.
