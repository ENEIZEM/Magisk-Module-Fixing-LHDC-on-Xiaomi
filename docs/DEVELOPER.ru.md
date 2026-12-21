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
| Наушники | OPPO Enco X3s |

Нельзя переносить модуль простой заменой имени устройства. Для другой прошивки нужно заново изучить Bluetooth-библиотеки, XML аудиополитики, HAL, VINTF-регистрацию, SELinux-контексты и хэши сборки.

## Структура репозитория

- `README.md`, `README.ru.md`: пользовательская документация на двух языках.
- `module/module.prop`: ID, версия, авторы и URL updateJson.
- `module/customize.sh`: проверки точной модели/сборки; исходные/итоговые SHA-256 библиотек; overlay feature-флага; преобразование QTI audio policy; проверка XML; SELinux-контекст и права. Скрипт не ищет и не отключает другие ID модулей.
- `module/system/system_ext/lib` и `lib64`: места для ARM32/ARM64 `libbluetooth_qti.so`. Проприетарные библиотеки в исходном репозитории не хранятся.
- `module/META-INF`: точка входа установщика Magisk для recovery ZIP.
- `module/README.txt`, `module/SHA256SUMS.txt`: памятка внутри архива и хэши библиотек.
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

Установщик и хостовый патчер отказываются работать с неизвестным исходным хэшем, проверяют границы смещения и сверяют итоговый хэш. Нельзя копировать смещения на другую сборку.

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

При подключённых Enco X3s и включённой музыке подтверждены:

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

Безопасный способ доставки пока не определён: изменение DEX аннулирует подпись APK; переподпись другим ключом не равнозначна platform-сертификату ROM и может привести к ошибкам Package Manager / shared UID или нарушить привилегированное поведение. APK не изменялся, не переподписывался, не устанавливался и не включался в Magisk-модуль. Не заменять установленный Settings APK. Предпочтительный обратимый proof of concept — runtime-hook, ограниченный com.android.settings, если нужный фреймворк уже установлен и проверен на совместимость. При runtime-проверке сравнить выбранную строку меню, запрос codecSpecific1, Bluetooth readback и фактический режим/битрейт энкодера.

## Дополнительный модуль LSPosed

Отдельный проект Android APK находится в `optional-lsposed/lhdc-bitrate-fix/`. Он использует legacy Xposed API 82 и указывает `com.android.settings` как единственную рекомендуемую область действия. Код отслеживает загрузку классов в процессе Settings, после чего перехватывает:

- `BluetoothA2dpConfigStore.setLhdcSpecificValue(int)` — преобразует пять значений штатного Preference в индексы LHDC [3,5,6,7,9].
- `BluetoothLHDCAudioQualityPreferenceController.getCurrentA2dpSettingIndex(BluetoothCodecConfig)` — преобразует ответ кодека обратно в строку меню.

Это proof of concept. APK пока не собран и не проверен в runtime. В проект добавлены unit-тесты таблицы и workflow GitHub Actions для сборки.

Полученный APK устанавливается как обычное Android-приложение. Затем его нужно вручную включить в LSPosed Manager и проверить, что выбрана только область действия `com.android.settings`. Модуль не копируется в специальную папку LSPosed: Android устанавливает APK через Package Manager, после чего LSPosed обнаруживает его и позволяет включить. Метаданные scope рекомендуют пакет Settings, но не включают модуль автоматически.

Не автоматизировать LSPosed Manager через изменение его приватной базы данных или внутренних файлов из Magisk-установщика. Публиковать модуль отдельным APK asset релиза только после сборки и проверки на устройстве. Базовый Magisk-модуль не должен скрытно устанавливать или включать его.



### Статус сборки и тестирования

GitHub Actions run 50860488595 успешно завершился 21.12.2026. Компиляция Gradle, unit-тесты таблицы, сборка APK и загрузка artifact прошли. Полученный APK — debug-сборка, а не пакет с постоянной release-подписью. На целевом телефоне он пока не установлен и не проверен в runtime. Постоянный ключ подписи проекта ещё не настроен; если последующий APK будет подписан другим ключом, перед установкой может потребоваться удалить тестовую сборку.

После активации ищи в логах LSPosed Manager тег `[LHDC-V5-Bitrate-Fix]`. Ожидаются сообщения о распознавании поддерживаемой сборки, установке обоих hooks и преобразовании прямого/обратного значения. Пока эти сообщения не получены, работу модуля нельзя считать подтверждённой.

## Источники

- [Руководство по Magisk modules](https://topjohnwu.github.io/Magisk/guides.html)
- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [Android 13 BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)
