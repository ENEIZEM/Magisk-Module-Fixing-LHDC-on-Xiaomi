**Языки**: [English](RESEARCH.md) | [Русский](RESEARCH.ru.md)

# Технические выводы: LHDC V5 на Redmi Note 12 Pro 4G

## Проверенная конфигурация

- Xiaomi Redmi Note 12 Pro 4G, модель §2209116AG§, codename §sweet§.
- Qualcomm SM7150; board platform §sm6150§.
- Android 13 / SDK 33, HyperOS §V816.0.34.0.THGMIXM§.
- Наушники: OPPO Enco X3s.

Эти результаты относятся только к указанному устройству и прошивке. Это не универсальный Qualcomm LHDC-патч.

## Что подтверждено

### Флаг Xiaomi

В исходном §/product/etc/device_features/sweet.xml§ находилось §support_lhdc=false§. Модуль меняет только это значение на §true§. Параметр §support_lhdc_offload§ не добавляется и не меняется.

### Whitelist Qualcomm LHDC V5

Qualcomm QTI Bluetooth-библиотека отклоняла имя продукта §sweet§ в проверке §is_support_lhdc5()§. Модуль применяет build-specific патч к ARM32- и ARM64-библиотекам §libbluetooth_qti.so§.

| ABI | Смещение файла | Изменение инструкции | SHA-256 оригинала | SHA-256 патча |
|---|---:|---|---|---|
| ARM64 | §0x48E228§ | §CSET W0, EQ§ → §MOV W0, #1§ | §4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734§ | §6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14§ |
| ARM32 Thumb | §0x2EB9C2§ | Возврат bool → §MOVS R0,#1; NOP; NOP§ | §6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e§ | §a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff§ |

Патчер проверяет полные хэши исходного и итогового файлов. Эти смещения нельзя применять к другой сборке прошивки.

### Маршрутизация QTI A2DP audio policy

В активной аудиополитике находились незагружаемый legacy-модуль §a2dp§ и дублирующие A2DP-выходы в §primary§. Systemless-исправление удаляет эти записи и подключает существующий vendor-файл §/vendor/etc/bluetooth_qti_audio_policy_configuration.xml§. Установщик проверяет ожидаемую структуру XML и сохраняет исходный SELinux-контекст и права файла.

Физические файлы §/vendor§ и VINTF не изменяются.

### Проверка воспроизведения

При подключённых Enco X3s и включённой музыке подтверждено следующее:

- Bluetooth сообщает LHDC V5, тип кодека 19, 48 кГц, 24 бит, stereo.
- Audio-policy модуль §bluetooth_qti§ загружен и имеет ненулевой handle.
- AudioFlinger направляет звук в §AUDIO_DEVICE_OUT_BLUETOOTH_A2DP§.
- Программный LHDC V5 encoder читает PCM и выдаёт закодированные пакеты.

Это подтверждает программный путь кодирования LHDC V5, но не аппаратный offload. Общее поле §A2dpOffloadEnabled§ не доказывает, что именно LHDC работает через аппаратную разгрузку.

## Состояние битрейта

В Developer options доступны фиксированные режимы качества, включая 900 кбит/с, и адаптивный режим. Пункт меню — это запрос, а не доказательство фактической скорости энкодера.

Последний тест с выбором 900 кбит/с показал:

- Вызов A2DP codec-preference API состоялся.
- Bluetooth-служба получила §codecSpecific1=0x8003§; native callback вернул то же значение.
- Bluetooth dump показал §LOW_256 / 256000 бит/с§.
- В логах энкодера текущая скорость составляла около **259–264 кбит/с**, загрузка пакета — 97,44%.

Измерения энкодера согласуются с режимом LOW_256. Они не подтверждают передачу на 900 кбит/с. Сообщение vendor-парсера §HIGH (900 Kbps)§ является промежуточным результатом обработки конфигурации, а не итоговым статусом энкодера.

Почему видимый пункт 900 кбит/с приводит к §0x8003§, пока не установлено. Перед попыткой принудительно менять битрейт нужно разобраться с OEM-маппингом меню и vendor-путём обработки конфигурации.

### Справочная таблица индексов LHDC V5

Таблица используется для интерпретации §codecSpecific1§. Фактический режим нужно подтверждать по runtime-статусу энкодера.

| codecSpecific1 | Индекс | Режим | Номинал при 48 кГц |
|---:|---:|---|---:|
| §0x8003§ | 3 | LOW_256 | 256 кбит/с |
| §0x8004§ | 4 | LOW_320 | 320 кбит/с |
| §0x8005§ | 5 | LOW | 400 кбит/с |
| §0x8006§ | 6 | MID | 500 кбит/с |
| §0x8007§ | 7 | HIGH | 900 кбит/с |
| §0x8008§ | 8 | HIGH1 | 1000 кбит/с |
| §0x8009§ | 9 | AUTO/adaptive | Адаптивный |

§mCodecPriority=1000000§ — значение приоритета, а не битрейт. Значение §codecSpecific2=0xC000§ отдельно не расшифровано.

### Реализация в OEM Settings

Переданный системный APK `/system_ext/priv-app/Settings/Settings.apk` имеет SHA-256 `74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1`. В `classes2.dex` найдены классы `BluetoothLHDCAudioQualityPreferenceController` и `BluetoothA2dpConfigStore`.

Декомпилированный контроллер подтверждает источник несоответствия при выборе 900 кбит/с:

- displayPreference() формирует пять пунктов меню программно; в просмотренном Smali подписи создаются отдельно, а не берутся напрямую из массива titles.
- writeConfigurationValues() вызывает findIndexOfValue(). Этот метод возвращает позицию выбранной строки (0–4), а не числовое значение entryValue. Затем контроллер добавляет к позиции 0x8000. Поэтому четвёртая строка меню (900 кбит/с, позиция 3) отправляется как 0x8003. Это полностью совпадает с перехваченным Bluetooth-запросом и режимом энкодера LOW_256.
- BluetoothA2dpConfigStore.setLhdcSpecificValue() сохраняет число, а createCodecConfig() без изменений передаёт его в BluetoothCodecConfig.Builder.setCodecSpecific1(). В этом классе дополнительного преобразования нет.
- getCurrentA2dpSettingIndex() читает младший байт, но все индексы выше 4 ограничивает строкой меню 4. Поэтому корректный ответ 0x8007 отображался бы как последний пункт Auto, а не как строка 900 кбит/с.

#### Результаты чтения resources.arsc

Файл resources.arsc был успешно прочитан стандартным Arsc Editor в MT Manager. Arsc Editor+ при открытии этой таблицы ресурсов выдал “No a dex or arsc project”; для просмотра ресурсов APK подходит обычный Arsc Editor.

| ID ресурса | Ресурс | Извлечённые значения |
|---|---|---|
| 0x7f030065 | bluetooth_a2dp_codec_lhdc_playback_quality_values | 32768, 32769, 32770, 32771, 32772 (0x8000–0x8004) |
| 0x7f030064 | bluetooth_a2dp_codec_lhdc_playback_quality_titles | 256, 320, 500/560, 900 кбит/с, Best effort (Auto bit rate) |
| 0x7f030063 | bluetooth_a2dp_codec_lhdc_playback_quality_summaries | Optimized for low latency; Optimized for connection quality; Balanced audio and connection quality; Optimized for audio quality; Best effort (Auto bit rate) |

В каждом массиве пять элементов. Массив entryValues задаёт идентификаторы пунктов Preference, а findIndexOfValue() возвращает позицию элемента. Поэтому простая замена пяти чисел в resources.arsc не исправит ошибку: Smali использует позицию, а не числовое содержимое entryValue.

Перед окончательным выбором второго значения нужно разрешить одно расхождение: извлечённый массив titles называет вторую строку 320 кбит/с, тогда как ранее просмотренный Smali displayPreference() выглядит так, будто формирует вторую видимую подпись с аргументом 400. В этом пути контроллер напрямую не читает массив titles. Проверь подпись второй строки в работающем меню Developer options (либо сами ресурсы R$string, на которые ссылается Smali):
- Если в меню вторая строка — 320 кбит/с, позиции меню 0–4 должны преобразовываться в индексы качества LHDC [3, 4, 6, 7, 9].
- Если в меню вторая строка — 400 кбит/с, позиции 0–4 должны преобразовываться в [3, 5, 6, 7, 9].

Остальные строки согласуются: 256 → индекс 3, 500/560 → 6, 900 → 7, Auto → 9. Обратное преобразование должно связывать индекс 3 со строкой 0; индекс 4 или 5 — со строкой 1 (оба значения можно принимать как совместимые варианты ранее сохранённой настройки); индекс 6 — со строкой 2; индекс 7 — со строкой 3; индекс 9 — со строкой 4. Неизвестные значения должны приводить к строке по умолчанию, а не автоматически считаться Auto только потому, что индекс больше 4.

#### Что потребуется исправить в Settings (пока не реализовано)

1. В writeConfigurationValues() оставить findIndexOfValue() только для определения позиции выбранной строки, проверить диапазон 0–4, затем применить явную таблицу из пяти соответствий «позиция → индекс качества». Сформировать codecSpecific1 с существующим тегом LHDC 0x8000 и преобразованным индексом.
2. В getCurrentA2dpSettingIndex() проверить тег LHDC и использовать обратную таблицу «индекс качества → позиция меню». Не ограничивать все значения выше 4 строкой 4.
3. BluetoothA2dpConfigStore не менять: его текущее поведение передачи значения без изменений корректно.
4. Не пытаться исправить ошибку простой заменой массива values. Не менять codecSpecific2, codecSpecific3, codecSpecific4, приоритет кодека, свойства Bluetooth offload, vendor-библиотеки или encoder handle.
5. Не заявлять о работе на 900 кбит/с, пока запрос, Bluetooth readback и runtime-статус энкодера не покажут согласованный результат.

Settings APK пока не изменялся, не переподписывался и не устанавливался. Изменение DEX аннулирует существующую подпись APK; подпись другим ключом не равнозначна platform-сертификату ROM и может привести к отказу проверки Package Manager / shared UID или повлиять на привилегированное поведение. Не заменяй установленный системный APK и пока не добавляй эту правку в основной Magisk-модуль. Предпочтительный путь для обратимого proof of concept — runtime-hook (например, LSPosed-модуль, ограниченный процессом com.android.settings), если фреймворк уже доступен и совместим. Перед включением нужно подтвердить точные сигнатуры методов и способ восстановления.
Сохранённый вывод dumpsys package com.android.settings подтверждает, что системному пакету Settings выданы BLUETOOTH_CONNECT и BLUETOOTH_PRIVILEGED (granted=true). Поиск в shell_permissions.txt не сработал: findstr сообщил, что не может открыть этот файл; это ничего не доказывает о правах shell. Команда pm check-permission в используемой оболочке Android 13 недоступна. Эти результаты не означают, что обычное приложение или shell может вызывать привилегированный API.

### Проверка существующих публичных проектов и подход через LSPosed

В открытых проектах найден **ExtA2DP** — LSPosed-модуль для добавления A2DP-кодеков:

- В README он описан как модуль расширения кодеков, а пункт "Fix codec quality selection" указан среди нерешённых задач.
- Для Android 13 последним обозначен релиз v2.3.0. В описании v2.2.5 упомянуто исправление пустых меню выбора кодека и битрейта в SettingsUI, но это не документирует исправление преобразования позиции строки в индекс LHDC, которое требуется на этой прошивке.
- В v2.1.1 изменены таблицы адаптивного битрейта LHDC V5 (для 48 кГц: 256, 320, 400, 400, 500, 500, 900). Это настройка адаптивного алгоритма энкодера, а не исправление маппинга фиксированного режима в OEM Settings.

Готового опубликованного модуля с точным парным исправлением для этого Settings-контроллера не найдено. ExtA2DP не является готовой заменой для этой задачи на данном устройстве; не устанавливать его вместо нашего исправления.

Целевая LSPosed v2.2.3 (сборка 7982, выпуск 18.12.2026) поддерживает legacy Xposed API и современный libxposed API. Поэтому исходник дополнительного модуля создан с legacy-точкой входа Xposed API 82, чтобы сохранить совместимость и со старыми версиями LSPosed. Официальные источники: [README ExtA2DP](https://github.com/anonymix007/ExtA2DP), [релизы ExtA2DP](https://github.com/anonymix007/ExtA2DP/releases), [README и совместимость LSPosed](https://github.com/LSPosed/LSPosed#readme).

#### Дополнительный LSPosed proof of concept

Исходный проект находится в `optional-lsposed/lhdc-bitrate-fix/`. Это обычный Android APK-модуль (не ZIP для Magisk), область действия которого ограничена `com.android.settings`. Он перехватывает setter ConfigStore для прямого преобразования и reader текущего индекса в контроллере для обратного преобразования. Таблица — [3,5,6,7,9]. Старые позиционные значения 0–2 сохраняются как алиасы отображения, чтобы прежние настройки, записанные штатным ошибочным контроллером, не отображались внезапно как Auto.

На этом этапе это только экспериментальный исходный код: APK ещё не собран, не установлен и не проверен на телефоне. Обычный путь активации: установить APK → включить модуль в LSPosed Manager → проверить область действия только Settings → принудительно остановить Settings или перезагрузить телефон. Метаданные предлагают scope Settings, но не включают модуль автоматически.

Основной Magisk-установщик не будет изменять базу LSPosed Manager, принудительно включать модуль или скрытно устанавливать APK. Стабильного документированного публичного переключателя для включения стороннего модуля из `customize.sh` нет. После сборки и проверки на телефоне публиковать APK отдельным asset релиза, сохраняя независимость базового Magisk-пакета.

## Почему модуль не принудительно меняет битрейт

В encoder-библиотеке есть функции управления битрейтом, но setter требует действующий encoder handle. Жизненный цикл этого handle и корректный путь вызова в данной vendor-сборке не подтверждены. Угадывание указателя или слепой патч поля конфигурации может нарушить работу Bluetooth или рассогласовать конфигурации телефона и наушников.

Поэтому основной модуль не фиксирует битрейт и не меняет свойства Bluetooth offload. Отдельный временный тест свойства §persist.bluetooth.a2dp_offload.disabled§ нарушил маршрутизацию звука и не повысил битрейт LHDC; не используйте это свойство как исправление LHDC.

## Полезная диагностика

Подключите наушники, включите музыку и проверьте активный кодек и аудиомаршрут:

§§§sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|codecName:|mCodecSpecific1|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|a2dp|A2DP|Handle:|Available output devices'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:|Sample rate:'
§§§

Чтобы записать изменение настройки во время воспроизведения:

§§§sh
adb logcat -c
# Выберите качество и затем сохраните журнал:
adb logcat -d -v threadtime > lhdc_preference_capture.txt
§§§

В Windows CMD отфильтруйте сохранённый журнал:

§§§bat
findstr /I "DevSettingsDashboard BluetoothA2dp setCodecConfigPreference A2dpService A2dpNativeInterface a2dp_vendor_lhdcv5 lhdcv5BT_enc a2dp_vendor_lhdcv5_encoder" lhdc_preference_capture.txt
§§§

Не считайте надпись в Developer options измеренным битрейтом. Сверяйте конфигурацию кодека и статус энкодера.

## Портирование

Для другого устройства или ROM заново проверьте Bluetooth-библиотеки, исходные хэши, структуру audio policy, HAL, VINTF, SELinux-контексты и runtime-поведение. Не используйте повторно фиксированные смещения и предположения о структуре XML. См. [заметки разработчика](DEVELOPER.ru.md) и [памятку по портированию](PORTING.ru.md).

## Источники

- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [LHDC V5 encoder и справочная таблица индексов качества](https://github.com/WillyBilly06/LHDC-V5-Encoder)
- [Исходник Android 13 A2DP Developer options controller](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android13-release/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java)
- [Android BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)
