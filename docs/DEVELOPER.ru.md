**Языки**: [English](DEVELOPER.md) | [Русский](DEVELOPER.ru.md)

# Заметки разработчика

## Проверенная конфигурация

| Свойство | Значение |
|---|---|
| Устройство | Redmi Note 12 Pro 4G |
| Модель | 2209116AG |
| Codename | sweet |
| SoC | Qualcomm SM7150 |
| Board platform | sm6150 |
| Android / SDK | Android 13 / 33 |
| Сборка ROM | V816.0.34.0.THGMIXM |
| Наушники | LHDC V5, поддержка до 1 Мбит/с |

Нельзя переносить модуль простой заменой имени устройства. Для другой прошивки нужно заново изучить Bluetooth-библиотеки, XML аудиополитики, HAL, VINTF-регистрацию, SELinux-контексты и хэши сборки.

## Структура репозитория

- `README.md`, `README.ru.md`: пользовательская документация на двух языках.
- `magisk-module/module.prop`: ID, версия, авторы и URL updateJson.
- `magisk-module/customize.sh`: проверки точной модели/сборки; исходные/итоговые SHA-256 библиотек; overlay feature-флага; преобразование QTI audio policy; проверка XML; SELinux-контекст и права. Скрипт не ищет и не отключает другие ID модулей.
- `magisk-module/system/system_ext/lib` и `lib64`: места для ARM32/ARM64 `libbluetooth_qti.so`. Проприетарные библиотеки в исходном репозитории не хранятся.
- `magisk-module/META-INF`: точка входа установщика Magisk для recovery ZIP.
- `magisk-module/README.txt`, `magisk-module/SHA256SUMS.txt`: памятка внутри архива и хэши библиотек.
- `tools/patch_whitelist.py`: патчер с проверкой SHA-256.
- `tools/build_module.py`: сборщик Magisk ZIP из оригинальных библиотек телефона.
- `docs/RESEARCH.ru.md`: подтверждённые технические выводы, диагностические команды и состояние битрейта.
- `docs/PORTING.ru.md`: порядок исследования другого устройства.

Файл `system/vendor/etc/audio/audio_policy_configuration.xml` создаётся установщиком на телефоне из активного XML конкретной прошивки. Это не универсальный статический policy-файл.

## Исправление 1: feature flag Xiaomi

В оригинальном `/product/etc/device_features/sweet.xml` было:

```xml
<bool name="support_lhdc">false</bool>
```

Параметра `support_lhdc_offload` в этом файле не было. Модуль systemless-способом меняет только `support_lhdc` на `true`. На этой прошивке feature flag необходим, но сам по себе недостаточен.

## Исправление 2: Qualcomm LHDC V5 whitelist

Наушники объявляли LHDC V5 наряду с SBC и AAC. Qualcomm Bluetooth-библиотека содержала `is_support_lhdc5()`, которая проверяла `ro.product.device` по фиксированному allowlist без `sweet`. Патч меняет результат этой проверки; он не добавляет энкодер и не реализует LHDC заново.

### Бинарные изменения

| ABI | Overlay-путь | Смещение файла | Изменение инструкции | SHA-256 оригинала | SHA-256 патча |
|---|---|---:|---|---|---|
| ARM64 | `system/system_ext/lib64/libbluetooth_qti.so` | `0x48E228` | `CSET W0, EQ` → `MOV W0, #1` | `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734` | `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14` |
| ARM32 Thumb | `system/system_ext/lib/libbluetooth_qti.so` | `0x2EB9C2` | возврат bool → `MOVS R0,#1; NOP; NOP` | `6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e` | `a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff` |

Установщик не сканирует библиотеку в поисках похожих инструкций. Он сравнивает полный SHA-256 с известным исходным/уже пропатченным файлом, копирует библиотеку в systemless overlay и применяет фиксированное изменение по offset только к точному stock SHA. Затем проверяет итоговый SHA-256; неизвестные файлы отклоняются. Поэтому это не слепая подмена заранее собранным ELF, но и не универсальный signature scanner: offsets и hashes привязаны к этому build.

### Повторная сборка

Установочный ZIP не содержит проприетарные Qualcomm-библиотеки. Во время установки `customize.sh` находит на телефоне проверенную исходную или точно пропатченную ARM32/ARM64-библиотеку. Патч применяется только к известным исходным файлам; неизвестные бинарники отклоняются.

Собрать ZIP из исходников:

```sh
python tools/build_module.py --output dist/LHDC_Xiaomi_Sweet.zip
```

Для отдельного воспроизведения бинарного патча на ПК извлеките нетронутые библиотеки из проверенной прошивки и выполните:

```sh
python tools/patch_whitelist.py --arm32 libbluetooth_qti32.so --arm64 libbluetooth_qti64.so --out-dir patched
```

Не подставляйте библиотеки от другой сборки.

## Исправление 3: QTI A2DP audio-policy routing

В активной аудиополитике находились незагружаемый legacy-модуль `a2dp` и дублирующие A2DP output ports/routes под `primary`. В проверенной прошивке также присутствуют QTI policy и HAL:

- `/vendor/etc/bluetooth_qti_audio_policy_configuration.xml`
- `/vendor/lib/hw/audio.bluetooth_qti.default.so`
- `/vendor/lib64/hw/audio.bluetooth_qti.default.so` (если есть)

Установщик удаляет дублирующие A2DP-записи и legacy-модуль, затем подключает существующую vendor QTI policy. Он проверяет XML и создаёт systemless overlay с исходным SELinux-контекстом и правами root:root 0644. Физические файлы `/vendor` и VINTF не меняются.

При обновлении с прежней тестовой конфигурации сначала отключите или удалите старые отдельные audio-policy overlays и перезагрузите телефон. Для чистой установки другие Magisk-модули не нужны.

## Проверка runtime

При подключённых наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке и включённой музыке подтверждены:

- `codecName:LHDC V5`, 48 кГц, 24 бит, stereo.
- Ненулевой audio-policy handle у `bluetooth_qti`.
- Активный выход AudioFlinger `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP`.
- PCM поступает в audio HAL, а программный LHDC V5 encoder выдаёт пакеты.

Это подтверждает программный путь кодирования, но не конкретный битрейт. Текущий результат измерений приведён в [технических выводах](RESEARCH.ru.md).

## Маппинг LHDC в меню Settings (только исследование)

Системный APK Settings Android 13 изучен статически; исходный SHA-256 записан в RESEARCH.ru.md. Важные классы: BluetoothLHDCAudioQualityPreferenceController и BluetoothA2dpConfigStore.

Ошибка прямого преобразования находится в Preference-контроллере: findIndexOfValue() возвращает позицию строки, но код использует её как индекс качества кодека. Обратный обработчик также ограничивает все индексы выше 4 последней строкой. ConfigStore только передаёт значение без изменений, его трогать не нужно.

Вторая строка работающего меню подтверждена как 400 кбит/с. Использовать фиксированную таблицу «позиция → индекс» [3,5,6,7,9]. Обратный обработчик должен преобразовывать 3→строка 0, 5→строка 1, 6→строка 2, 7→строка 3, 9→строка 4; неизвестные значения должны переходить к значению Preference по умолчанию.

Изменять нужно обе функции в паре: writeConfigurationValues() и getCurrentA2dpSettingIndex(). Не менять ConfigStore, массив entryValues, codec fields 2–4, offload-свойства или внутренности энкодера ради этой правки.

Системный Settings APK остаётся нетронутым и не переподписывается проектом. Runtime LSPosed подтвердил прямое преобразование Settings → Bluetooth; обратный reader hook не найден. До native-коррекции Java-only тест не достигал 900 кбит/с. Последующий отдельный Frida in-memory тест исправленной QTI normalization подтвердил active `0x8007` и QTI state `HIGH_900 / 900000`; независимое измерение post-patch медиапотока ещё не выполнено. См. отчёт runtime-диагностики и карту native-библиотек.

## Дополнительный модуль LSPosed

Отдельный APK-проект находится в `lsposed-module/`. Он использует legacy Xposed API 82 и рекомендует два scope: `com.android.settings` и `com.android.bluetooth`. Массив scope в APK уже содержит оба пакета; пользователь всё равно должен вручную включить модуль и выбрать области действия в LSPosed Manager.

Модуль перехватывает setter ConfigStore и создание codec config в Settings, а затем наблюдает Android BluetoothA2dp API и путь через Bluetooth service/native interface. Прямое преобразование строк меню — [3,5,6,7,9].

### Результат runtime-теста

Java-only runtime-проверка сборки 0.3.0-diagnostics подтвердила: 256 кбит/с преобразуется из `0x8000` в `0x8003` и меняет активный кодек/HCI-медиапоток; 900 кбит/с преобразуется из `0x8003` в `0x8007`, доходит до BluetoothA2dp, A2dpService, A2dpCodecConfig и A2dpNativeInterface, а Java/JNI-обёртка возвращает `true`. До исправления QTI normalization следующее активное событие всё равно сообщало `0x8003` / LOW_256.

Отдельный Frida in-memory тест позднее исправил восемь инструкций QTI normalization в памяти Bluetooth process. Setter-вызовы получили max=7, min=0 и target=7 (status 0); отдельный dumpsys показал активный `0x8007` и `HIGH_900 / 900000`. Это подтверждает native correction для проверенной ARM64 patched library, но не измеряет независимо скорость медиапотока. Frida-тест не является функцией текущего LSPosed APK.

### Известные ограничения хуков

Runtime-журнал сообщает, что обратный хук чтения текущей строки не найден в `BluetoothQualityDialogPreferenceController`; отображение обратного readback пока не проверено. Также диагностическая попытка перехвата абстрактного базового `writeConfigurationValues(int)` завершается ошибкой, но хук конкретного override установлен и работает. Перехват abstract base method не даёт дополнительного покрытия: конкретный override уже перехватывается и выполняется.

См. [отчёт runtime-диагностики](LSPOSED_RUNTIME_DIAGNOSTICS.ru.md) и [README LSPosed-модуля](../lsposed-module/README.ru.md). Текущий APK остаётся отдельной debug-сборкой. Он содержит Java mapping и диагностические hooks, но пока не содержит native/JNI helper для QTI patch.

## Источники

- [Руководство по Magisk modules](https://topjohnwu.github.io/Magisk/guides.html)
- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [Android 13 BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)

## Инструменты анализа native LHDC

В tools добавлены read-only утилиты:
- tools/inspect_bt_dump.py — извлекает обезличенное состояние codecSpecific1, LHDC quality/bitrate, A2DP TxQueue и историю codec config из dumpsys bluetooth_manager; дополнительно фиксирует только compression envelope/hash BTSNOOP summary, не декодируя его бинарный schema.
- tools/inspect_elf.py — читает ELF64 section headers, dynsym/symtab, строки и relocation symbols; при наличии llvm-objdump может запросить дизассемблирование указанного ELF VA диапазона.
- tools/extract_elf_tables.py — извлекает uint32 массивы из ELF symbols, в том числе backend bitrate lookup tables.
- tools/inspect_lhdc_logcat.py — суммирует LHDC encoder/setter/getter и offload сообщения logcat без вывода сырых строк и идентификаторов.
- tools/README.md — команды, ограничения и различие ELF VA/file offset/runtime address.

Синтаксис можно проверить через python -m py_compile tools/inspect_bt_dump.py tools/inspect_elf.py tools/extract_elf_tables.py tools/inspect_lhdc_logcat.py. Для воспроизведения выводов dumpsys используйте локальный capture, а для native analysis — точные ELF-файлы с проверенными SHA-256. Сами проприетарные бинарники и необработанные Bluetooth captures в репозитории не хранятся.
- tools/frida/lhdc_v5_trace.js — read-only runtime trace экспортов LHDC V5 encoder; фиксирует setter/getter/ABR аргументы и caller offsets, не меняет вызовы.
