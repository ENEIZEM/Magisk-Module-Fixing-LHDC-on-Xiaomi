**Языки**: [English](README.md) | [Русский](README.ru.md)

# LHDC V5 Bitrate Fix — дополнительный модуль LSPosed

Отдельный Android APK-модуль для проверенной сборки Redmi Note 12 Pro 4G. Это не Magisk ZIP, и он не входит в основной Magisk-пакет.

## Целевая конфигурация

- Redmi Note 12 Pro 4G, модель `2209116AG`, codename `sweet`
- Android 13 / SDK 33
- HyperOS `V816.0.34.0.THGMIXM`
- наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке
- LSPosed v2.2.3; legacy Xposed API 82

Перед установкой хуков модуль проверяет целевую сборку. В рекомендованный scope LSPosed входят оба пакета: `com.android.settings` и `com.android.bluetooth`.

## Назначение модуля и границы текущей сборки

Контроллер OEM Settings использует позицию выбранной строки меню как индекс качества LHDC. Для этой прошивки соответствие выглядит так:

| Строка меню | Индекс качества LHDC | `codecSpecific1` |
|---|---:|---:|
| 256 кбит/с | 3 | `0x8003` |
| 400 кбит/с | 5 | `0x8005` |
| 500/560 кбит/с | 6 | `0x8006` |
| 900 кбит/с | 7 | `0x8007` |
| Auto | 9 | `0x8009` |

Обратное преобразование реализовано в исходном коде, но reader-хук не найден в контроллере Settings этой прошивки. Обратное чтение и отображение строки пока не подтверждены на устройстве. Прямой mapping и reverse UI readback — части одной функции Settings mapping; считать обе runtime-проверенными нельзя.

## Установка и scope

1. Установи APK как обычное Android-приложение.
2. Открой LSPosed Manager → «Модули».
3. Включи **LHDC V5 Bitrate Fix**.
4. В Scope выбери оба пакета: `com.android.settings` и `com.android.bluetooth`.
5. Принудительно останови Settings и Bluetooth либо перезагрузи телефон.

Модуль включается вручную в LSPosed Manager. Основной Magisk-установщик не устанавливает APK и не редактирует приватные данные LSPosed Manager.

## Runtime-проверка

APK `0.3.0-diagnostics` установлен и проверен на целевом телефоне.

- Выбор 256 в 23:11:40.681 преобразован из `0x8000` в `0x8003`. Bluetooth затем сообщил активное значение `0x8003`; HCI-медиапоток сменился с пакетов 427 байт с интервалом 10 мс на пакеты 671 байт с интервалом 20 мс — это согласуется примерно с 260 кбит/с. В A2DP state log записаны STOPPED и затем STARTED примерно через секунду.
- Выбор 900 в 23:11:50.671 преобразован из Settings-значения `0x8003` в `0x8007`. Значение `0x8007` дошло до BluetoothA2dp, A2dpService, A2dpCodecConfig и A2dpNativeInterface. Java/JNI-обёртка вернула `true`.
- В Java-only тесте следующее событие активной конфигурации сообщило `0x8003`; HCI-размер и cadence остались прежними, dump показал `LOW_256 / 256000`. Позднее отдельный Frida in-memory тест (не функция APK) исправил native QTI normalization: encoder setters получили max=7, min=0 и target=7, все с status 0. Отдельный dumpsys показал активный `codecSpecific1=0x8007`, `HIGH_900 / 900000`.

**Вывод:** текущая сборка APK подтверждает только функцию Settings mapping. Native zero-limit normalization локализована и runtime-проверена отдельно через Frida на уже whitelist-patched ARM64 QTI library, но **ещё не интегрирована в APK**. Для переноса потребуется native/JNI helper в процессе `com.android.bluetooth`, защищённый SHA/build/ABI и восьмью byte checks, с надёжным запуском после загрузки QTI library и до первой normalizer call. Само значение QTI `900000` согласовано с активным `0x8007`, но post-patch HCI/RTP throughput пока отдельно не измерялся; 1 Мбит/с не проверялся. См. [native bitrate report](../docs/NATIVE_BITRATE_INVESTIGATION.ru.md) и [native library map](../docs/NATIVE_LIBRARY_MAP.ru.md).

Подробности — в [полном отчёте runtime-диагностики](../docs/LSPOSED_RUNTIME_DIAGNOSTICS.ru.md).

## Известные ограничения диагностики

- Reader-хук текущей строки меню не найден в `BluetoothQualityDialogPreferenceController`; runtime подтверждено только прямое преобразование Settings → Bluetooth.
- Попытка перехватить abstract base method `writeConfigurationValues(int)` не устанавливает hook, поскольку абстрактные методы не перехватываются. Конкретный override установлен и выполняется; перехват базового метода не добавляет дополнительного покрытия.
- `isSelectable=true` и успешный возврат Java/JNI-обёртки не доказывают, что применился конкретный индекс качества LHDC.

## Безопасность и откат

- Хуки Settings и Bluetooth ограничены точной проверенной моделью и сборкой.
- Bluetooth hooks в текущем APK наблюдательные: они не принуждают внутренности encoder и не меняют значения callback.
- Текущий APK не изменяет Settings.apk, vendor-файлы, audio-policy XML, VINTF, offload-параметры или память native encoder. Frida runtime patch — отдельный диагностический скрипт, не часть APK.
- Для отката отключи модуль в LSPosed Manager и принудительно останови Settings/Bluetooth либо перезагрузи телефон.

Это диагностическая debug-сборка, а не стабильный публичный релиз. Будущий APK с другой debug-подписью может потребовать удаления предыдущей тестовой версии перед установкой.
