**Языки**: [English](README.md) | [Русский](README.ru.md)

# LHDC V5 Fix для Xiaomi Redmi Note 12 Pro 4G (sweet)

Magisk-модуль для включения существующего программного пути LHDC V5 на Xiaomi Redmi Note 12 Pro 4G. Он объединяет три исправления: флаг LHDC в конфигурации Xiaomi, whitelist Qualcomm и маршрутизацию A2DP через QTI audio policy.

> [!WARNING]
> **Проверено только на этой конфигурации:** Redmi Note 12 Pro 4G, модель `2209116AG`, codename `sweet`, Qualcomm SM7150, Android 13 / SDK 33, HyperOS `V816.0.34.0.THGMIXM`. Не устанавливайте модуль на другую модель или сборку: Bluetooth-библиотеки зависят от прошивки.
>
> Заранее предусмотрите возможность отключить Magisk-модули через recovery или безопасный режим. Работа на фиксированных 900 кбит/с не подтверждена.

## Для пользователей

### Что делает модуль

1. **Флаг Xiaomi:** systemless-подменяет только `support_lhdc=false` на `true` в `/product/etc/device_features/sweet.xml`. Параметр `support_lhdc_offload` не добавляется и не меняется.
2. **Whitelist Qualcomm:** патчит ARM32- и ARM64-библиотеки `libbluetooth_qti.so`, чтобы проверка поддержки LHDC V5 принимала устройство `sweet`.
3. **Маршрутизация A2DP:** удаляет незагружаемый legacy-модуль политики `a2dp` и дублирующие A2DP-выходы из `primary`, затем подключает существующую vendor QTI policy.

Все изменения применяются через systemless Magisk overlays. Модуль не записывает данные напрямую в `/vendor`, не заменяет QTI HAL, не меняет VINTF, не добавляет энкодер и не меняет свойства Bluetooth offload.

### Совместимость

- Устройство: Xiaomi Redmi Note 12 Pro 4G, `2209116AG` / `sweet`.
- SoC: Qualcomm SM7150.
- ОС: Android 13 / SDK 33.
- Сборка ROM: `V816.0.34.0.THGMIXM`.
- Проверенные наушники: наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке.
- Требуется Magisk 20.4 или новее.

### Установка

1. Установите `LHDC_Xiaomi_Sweet.zip` через **Magisk → Модули → Установить из хранилища**.
2. Перезагрузите телефон.
3. Переподключите наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке.

Для чистой установки нужен только этот модуль. При переходе с прежней тестовой конфигурации сначала отключите или удалите старые отдельные LHDC / A2DP audio-policy overlays и перезагрузите телефон. Не накладывайте два исправления аудиополитики одновременно.

### Как проверить результат

Подключите наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке и включите музыку. В настройках Bluetooth рядом с наушниками может отображаться **LHDC** или **HD Audio**; точная надпись зависит от ROM. Это только быстрая проверка, а не доказательство битрейта.

Проверьте активный кодек и аудиомаршрут:

```sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|BT A2DP|Handle:'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:'
```

Ищите `codecName:LHDC V5`, `Current Codec: LHDC V5`, ненулевой handle у `bluetooth_qti` и активный выход `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP`. Фактический режим и битрейт показывает энкодер.

### Настройки разработчика и битрейт

Штатный контроллер Settings использовал позицию выбранной строки меню как индекс качества LHDC. Дополнительный LSPosed-модуль исправляет прямое преобразование на [3,5,6,7,9]. Runtime-тест подтвердил, что при выборе 900 кбит/с значение `codecSpecific1=0x8007` теперь проходит через Java-цепочку Android Bluetooth. Однако следующее событие активной конфигурации всё равно содержит `0x8003`; интервал HCI-пакетов и dump энкодера остаются согласованными с `LOW_256 / 256000`. Ошибка маппинга меню исправлена, но фактические 900 кбит/с **пока не достигнуты**. См. [отчёт runtime-диагностики](docs/LSPOSED_RUNTIME_DIAGNOSTICS.ru.md) и [технические выводы](docs/RESEARCH.ru.md).

### Дополнительный модуль LSPosed

Отдельный APK-проект находится в `lsposed-module/`. Он не включён в основной Magisk ZIP. Установи APK как обычное приложение, затем вручную включи модуль в LSPosed Manager с обоими scope: `com.android.settings` и `com.android.bluetooth`. Версия 0.3.0-diagnostics прошла runtime-тест: запрос 900 кбит/с корректно преобразуется и отправляется, но активный кодек остаётся LOW_256. Это диагностическая debug-сборка, а не стабильный публичный релиз. См. [инструкции модуля](lsposed-module/README.ru.md).

### Откат

Отключите модуль в Magisk и перезагрузите телефон. XML-флаг, библиотеки и аудиополитика применяются как systemless overlays; исходные vendor-файлы не перезаписываются. Если маршрутизация звука нарушилась, отключите этот модуль до тестирования других изменений аудиосистемы.

## Для разработчиков

- [Заметки разработчика и детали бинарного патча](docs/DEVELOPER.ru.md)
- [Технические выводы и состояние битрейта](docs/RESEARCH.ru.md)
- [Памятка по портированию](docs/PORTING.ru.md)
- [Лицензия проекта](LICENSE)

Проприетарные библиотеки Qualcomm не распространяются. При установке модуль сверяет SHA-256 исходных или уже пропатченных ARM32/ARM64-библиотек, патчит только известные исходные файлы, проверяет итоговые хэши и отклоняет неизвестные бинарники. Перед портированием изучите заметки разработчика.

## Обновления

Magisk получает метаданные из [update.json](update.json). В качестве release asset настроен архив `LHDC_Xiaomi_Sweet.zip`; для обновления внутри Magisk этот файл должен быть опубликован в GitHub Releases.

## Связь и поддержка

[Telegram: @ENEIZEM](https://t.me/ENEIZEM) · [Поддержать проект](https://www.donationalerts.com/r/eneizem)

**Авторы проекта:** ENEIZEM & OpenAI ChatGPT. Сторонний код Qualcomm, Xiaomi и Savitech используется на условиях соответствующих лицензий.

## Исследование native-цепочки и битрейта

Подробный [отчёт об исследовании native-битрейта](docs/NATIVE_BITRATE_INVESTIGATION.ru.md) описывает анализ Settings.apk, Smali/resources и расхождение max/target encoder bitrate. Дополнительные материалы: [карта Bluetooth-библиотек](docs/NATIVE_LIBRARY_MAP.ru.md) и [выводы по логам, условия сбора и команды ADB](docs/LOG_FINDINGS.ru.md).

### Обновление диагностики 23.12.2026

Новый live dumpsys подтверждает активный LHDC V5 LOW_256 / 256 kbit/s при codecSpecific1=0x8003 (48 kHz / 24 bit / stereo). Ранее отдельные captures связывали 0x8004 с LOW_320 / 320 kbit/s. Запрошенные 900 kbit/s по-прежнему не достигнуты; Java mapping исправлен, проблема остаётся ниже Java/JNI boundary. Сырые Bluetooth dumps не публикуются. См. [обновлённые выводы](docs/LOG_FINDINGS.ru.md), [native investigation](docs/NATIVE_BITRATE_INVESTIGATION.ru.md) и [read-only tools](tools/README.md).
