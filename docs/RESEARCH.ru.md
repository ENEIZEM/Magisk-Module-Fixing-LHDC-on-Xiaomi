**Языки**: [English](RESEARCH.md) | [Русский](RESEARCH.ru.md)

# Технические выводы: LHDC V5 на Redmi Note 12 Pro 4G

## Проверенная конфигурация

- Xiaomi Redmi Note 12 Pro 4G, модель `2209116AG`, codename `sweet`.
- Qualcomm SM7150; board platform `sm6150`.
- Android 13 / SDK 33, HyperOS `V816.0.34.0.THGMIXM`.
- Наушники: наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке.

Эти результаты относятся только к указанному устройству и прошивке. Это не универсальный Qualcomm LHDC-патч.

## Что подтверждено

### Флаг Xiaomi

В исходном `/product/etc/device_features/sweet.xml` находилось `support_lhdc=false`. Модуль меняет только это значение на `true`. Параметр `support_lhdc_offload` не добавляется и не меняется.

### Whitelist Qualcomm LHDC V5

Qualcomm QTI Bluetooth-библиотека отклоняла имя продукта `sweet` в проверке `is_support_lhdc5()`. Модуль применяет build-specific патч к ARM32- и ARM64-библиотекам `libbluetooth_qti.so`.

| ABI | Смещение файла | Изменение инструкции | SHA-256 оригинала | SHA-256 патча |
|---|---:|---|---|---|
| ARM64 | `0x48E228` | `CSET W0, EQ` → `MOV W0, #1` | `4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734` | `6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14` |
| ARM32 Thumb | `0x2EB9C2` | Возврат bool → `MOVS R0,#1; NOP; NOP` | `6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e` | `a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff` |

Патчер проверяет полные хэши исходного и итогового файлов. Эти смещения нельзя применять к другой сборке прошивки.

### Маршрутизация QTI A2DP audio policy

В активной аудиополитике находились незагружаемый legacy-модуль `a2dp` и дублирующие A2DP-выходы в `primary`. Systemless-исправление удаляет эти записи и подключает существующий vendor-файл `/vendor/etc/bluetooth_qti_audio_policy_configuration.xml`. Установщик проверяет ожидаемую структуру XML и сохраняет исходный SELinux-контекст и права файла.

Физические файлы `/vendor` и VINTF не изменяются.

### Проверка воспроизведения

При подключённых наушники с поддержкой LHDC V5 и битрейта до 1 Мбит/с в этом кодеке и включённой музыке подтверждено следующее:

- Bluetooth сообщает LHDC V5, тип кодека 19, 48 кГц, 24 бит, stereo.
- Audio-policy модуль `bluetooth_qti` загружен и имеет ненулевой handle.
- AudioFlinger направляет звук в `AUDIO_DEVICE_OUT_BLUETOOTH_A2DP`.
- Программный LHDC V5 encoder читает PCM и выдаёт закодированные пакеты.

Это подтверждает программный путь кодирования LHDC V5, но не аппаратный offload. Общее поле `A2dpOffloadEnabled` не доказывает, что именно LHDC работает через аппаратную разгрузку.

## Состояние битрейта

В Developer options доступны фиксированные режимы качества, включая 900 кбит/с, и адаптивный режим. Пункт меню — это запрос, а не доказательство фактической скорости энкодера.

Базовый тест показал, что штатный контроллер Settings отправлял `codecSpecific1=0x8003` для строки 900 кбит/с, поскольку использовал позицию строки вместо индекса качества LHDC. LSPosed исправляет прямое преобразование в runtime. Отдельный Frida in-memory тест исправленной QTI-нормализации затем подтвердил активную конфигурацию `0x8007` и QTI state `HIGH_900 / 900000`. Независимое измерение post-patch медиапотока и режим 1 Мбит/с ещё не выполнены.

### Справочная таблица индексов LHDC V5

Таблица используется для интерпретации `codecSpecific1`. Фактический режим нужно подтверждать по runtime-статусу энкодера.

| codecSpecific1 | Индекс | Режим | Номинал при 48 кГц |
|---:|---:|---|---:|
| `0x8003` | 3 | LOW_256 | 256 кбит/с |
| `0x8004` | 4 | LOW_320 | 320 кбит/с |
| `0x8005` | 5 | LOW | 400 кбит/с |
| `0x8006` | 6 | MID | 500 кбит/с |
| `0x8007` | 7 | HIGH | 900 кбит/с |
| `0x8008` | 8 | HIGH1 | 1000 кбит/с |
| `0x8009` | 9 | AUTO/adaptive | Адаптивный |

`mCodecPriority=1000000` — значение приоритета, а не битрейт. Значение `codecSpecific2=0xC000` отдельно не расшифровано.

### Реализация в OEM Settings

Переданный системный APK `/system_ext/priv-app/Settings/Settings.apk` имеет SHA-256 `74e036f010ce04eda15d84a133e5b7511bb93d9f96e2a26836c2f293adcc74b1`. В MT Manager файл APK был открыт через **DEX Editor+**, в `classes2.dex` изучены Smali-классы `BluetoothLHDCAudioQualityPreferenceController` и `BluetoothA2dpConfigStore` (два соответствующих Smali-файла).

Декомпилированный контроллер подтверждает источник несоответствия при выборе 900 кбит/с:

- displayPreference() формирует пять пунктов меню программно; в просмотренном Smali подписи создаются отдельно, а не берутся напрямую из массива titles.
- writeConfigurationValues() вызывает findIndexOfValue(). Этот метод возвращает позицию выбранной строки (0–4), а не числовое значение entryValue. Затем контроллер добавляет к позиции 0x8000. Поэтому четвёртая строка меню (900 кбит/с, позиция 3) отправляется как 0x8003. Это полностью совпадает с перехваченным Bluetooth-запросом и режимом энкодера LOW_256.
- BluetoothA2dpConfigStore.setLhdcSpecificValue() сохраняет число, а createCodecConfig() без изменений передаёт его в BluetoothCodecConfig.Builder.setCodecSpecific1(). В этом классе дополнительного преобразования нет.
- getCurrentA2dpSettingIndex() читает младший байт, но все индексы выше 4 ограничивает строкой меню 4. Поэтому корректный ответ 0x8007 отображался бы как последний пункт Auto, а не как строка 900 кбит/с.

#### Результаты чтения resources.arsc

Файл resources.arsc был успешно прочитан стандартным **ARSC Editor** в MT Manager (не ARSC Editor+). Arsc Editor+ при открытии этой таблицы ресурсов выдал “No a dex or arsc project”; для просмотра ресурсов APK подходит обычный Arsc Editor.

| ID ресурса | Ресурс | Извлечённые значения |
|---|---|---|
| 0x7f030065 | bluetooth_a2dp_codec_lhdc_playback_quality_values | 32768, 32769, 32770, 32771, 32772 (0x8000–0x8004) |
| 0x7f030064 | bluetooth_a2dp_codec_lhdc_playback_quality_titles | 256, 320, 500/560, 900 кбит/с, Best effort (Auto bit rate) |
| 0x7f030063 | bluetooth_a2dp_codec_lhdc_playback_quality_summaries | Optimized for low latency; Optimized for connection quality; Balanced audio and connection quality; Optimized for audio quality; Best effort (Auto bit rate) |

В каждом массиве пять элементов. Массив entryValues задаёт идентификаторы пунктов Preference, а findIndexOfValue() возвращает позицию элемента. Поэтому простая замена пяти чисел в resources.arsc не исправит ошибку: Smali использует позицию, а не числовое содержимое entryValue.

Само расхождение разрешено проверкой Smali `BluetoothLHDCAudioQualityPreferenceController`: второй видимый пункт программно создаётся с аргументом R$string `0x190`, то есть 400. Массив `bluetooth_a2dp_codec_lhdc_playback_quality_titles` в `resources.arsc` при этом содержит 320; это не меняет подпись, созданную программным путём контроллера. Поэтому фактическая таблица для этой прошивки однозначна: позиции меню 0–4 преобразуются в индексы качества LHDC **[3, 5, 6, 7, 9]**.

Обратное преобразование: индекс 3 → строка 0; 5 → строка 1; 6 → строка 2; 7 → строка 3; 9 → строка 4. Индекс 4 можно оставить как совместимый legacy-вариант второй строки. Неизвестные значения должны приводить к строке по умолчанию, а не автоматически считаться Auto только потому, что индекс больше 4.

#### Примечания по статическому патчу OEM Settings APK (не применялся)

Здесь зафиксирован парный DEX-патч, который может понадобиться только в случае будущего решения изменить OEM Settings APK статически. Системный Settings APK **не изменялся, не переподписывался и не устанавливался** этим проектом.

1. В `writeConfigurationValues()` оставить `findIndexOfValue()` только для определения позиции строки, проверить диапазон 0–4 и использовать явную таблицу «позиция → индекс качества» [3,5,6,7,9].
2. В `getCurrentA2dpSettingIndex()` проверить LHDC tag и применить обратную таблицу «индекс качества → строка меню». Не ограничивать все значения выше 4 последней строкой Auto.
3. Не менять `BluetoothA2dpConfigStore`: его передача значения без изменений корректна.
4. Не пытаться заменить DEX-логику одной только правкой values array. Не менять codecSpecific2/3/4, приоритет кодека, offload-свойства, vendor-библиотеки или encoder handles.

Обратимый LSPosed-модуль теперь реализует и runtime-проверяет **прямое** преобразование. Его обратный/current-row reader hook не найден в реальном Settings-контроллере, поэтому обратное отображение в UI пока ожидает исправления. Оставить системный Settings APK нетронутым; не включать дополнение в основной Magisk-пакет и не заявлять работу на 900 кбит/с, пока активный codec callback, Bluetooth dump и runtime-статус энкодера не покажут согласованный результат.

### Проверка существующих публичных проектов и подход через LSPosed

В открытых проектах найден **ExtA2DP** — LSPosed-модуль для добавления A2DP-кодеков:

- В README он описан как модуль расширения кодеков, а пункт "Fix codec quality selection" указан среди нерешённых задач.
- Для Android 13 последним обозначен релиз v2.3.0. В описании v2.2.5 упомянуто исправление пустых меню выбора кодека и битрейта в SettingsUI, но это не документирует исправление преобразования позиции строки в индекс LHDC, которое требуется на этой прошивке.
- В v2.1.1 изменены таблицы адаптивного битрейта LHDC V5 (для 48 кГц: 256, 320, 400, 400, 500, 500, 900). Это настройка адаптивного алгоритма энкодера, а не исправление маппинга фиксированного режима в OEM Settings.

Готового опубликованного модуля с точным парным исправлением для этого Settings-контроллера не найдено. ExtA2DP не является готовой заменой для этой задачи на данном устройстве; не устанавливать его вместо нашего исправления.

Целевая LSPosed v2.2.3 (сборка 7982, выпуск 18.12.2026) поддерживает legacy Xposed API и современный libxposed API. Поэтому исходник дополнительного модуля создан с legacy-точкой входа Xposed API 82, чтобы сохранить совместимость и со старыми версиями LSPosed. Официальные источники: [README ExtA2DP](https://github.com/anonymix007/ExtA2DP), [релизы ExtA2DP](https://github.com/anonymix007/ExtA2DP/releases), [README и совместимость LSPosed](https://github.com/LSPosed/LSPosed#readme).

#### Дополнительный модуль LSPosed — mapping Settings

Исходный APK-проект находится в `lsposed-module/`. Это обычный Android APK, а не Magisk ZIP. Он вручную включается в LSPosed Manager с двумя scope: `com.android.settings` и `com.android.bluetooth`.

Java-side runtime-тест подтверждает, что модуль преобразует строку 900 кбит/с в `0x8007` и передаёт это значение через BluetoothA2dp, A2dpService, A2dpCodecConfig и A2dpNativeInterface. Java/JNI-обёртка возвращает `true`. До исправления QTI zero-limit normalization следующая активная конфигурация оставалась `0x8003` / LOW_256.

Обратный/current-row hook не найден в реальном Settings-контроллере; поэтому прямой write mapping и обратное отображение текущей строки следует считать одной функцией mapping, но runtime подтверждено только прямое направление. Хук абстрактного базового `writeConfigurationValues(int)` не нужен: конкретный override установлен и работает. См. [runtime report](LSPOSED_RUNTIME_DIAGNOSTICS.ru.md) и [LSPosed README](../lsposed-module/README.ru.md).

Новый native-patch **не находится в текущем APK**. Frida runtime test — отдельный диагностический инструмент, который изменил память уже загруженной QTI library; он не является LSPosed-компонентом. Для переноса потребуется native/JNI helper в процессе `com.android.bluetooth`, защищённый проверками build/SHA/ABI и восьми instruction signatures, а также надёжный момент запуска после загрузки QTI library и до первого вызова normalizer.

## Состояние native encoder

Read-only Frida tracing локализовал clamp в QTI normalization: quality index 7 имеет внутреннее представление 11 (index+4), но старые P7 max/min lookup thresholds оставались в обычной шкале. При zero max QTI сравнивал 11 с 7 и записывал target index 3 / `0x8003`. Восемь ARM64 instruction replacements корректируют таблицы и masks, сохраняя явные peer min/max limits. Точные байты и stock/patched ELF comparison приведены в [карте native-библиотек](NATIVE_LIBRARY_MAP.ru.md).

Временный Frida in-memory test на уже whitelist-patched QTI library успешно применил patch и зафиксировал `set_max_bitrate(7)`, `set_min_bitrate(0)`, `set_bitrate(7)`, все с status 0. Отдельный dumpsys показал активные `codecSpecific1=0x8007`, `HIGH_900` и `900000`. Это подтверждает нормализацию и QTI-reported bitrate state, но не независимую скорость wire/media stream.

Процесс `com.android.bluetooth` загружает `/system/lib64/liblhdcv5BT_enc.so` и `/system/lib64/liblhdcv5.so`; device SHA-256 и exports описаны в [карте native-библиотек](NATIVE_LIBRARY_MAP.ru.md). 48-kHz backend table содержит индексы 7→900 и 8→1000 и не менялась. Постоянный patch не установлен, текущий LSPosed APK не содержит native helper, а режим 1 Мбит/с ещё не проверен.

## Полезная диагностика

Подключите наушники, включите музыку и проверьте активный кодек и аудиомаршрут:

```sh
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|codecName:|mCodecSpecific1|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|a2dp|A2DP|Handle:|Available output devices'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:|Sample rate:'
```

Чтобы записать изменение настройки во время воспроизведения:

```sh
adb logcat -c
# Выберите качество и затем сохраните журнал:
adb logcat -d -v threadtime > lhdc_preference_capture.txt
```

В Windows CMD отфильтруйте сохранённый журнал:

```bat
findstr /I "DevSettingsDashboard BluetoothA2dp setCodecConfigPreference A2dpService A2dpNativeInterface a2dp_vendor_lhdcv5 lhdcv5BT_enc a2dp_vendor_lhdcv5_encoder" lhdc_preference_capture.txt
```

Не считайте надпись в Developer options измеренным битрейтом. Сверяйте конфигурацию кодека и статус энкодера.

## Портирование

Для другого устройства или ROM заново проверьте Bluetooth-библиотеки, исходные хэши, структуру audio policy, HAL, VINTF, SELinux-контексты и runtime-поведение. Не используйте повторно фиксированные смещения и предположения о структуре XML. См. [заметки разработчика](DEVELOPER.ru.md) и [памятку по портированию](PORTING.ru.md).

## Источники

- [Savitech LHDC Codec for AOSP 13](https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2)
- [LHDC V5 encoder и справочная таблица индексов качества](https://github.com/WillyBilly06/LHDC-V5-Encoder)
- [Исходник Android 13 A2DP Developer options controller](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android13-release/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java)
- [Android BluetoothA2dp API](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-13.0.0_r1/framework/java/android/bluetooth/BluetoothA2dp.java)

## Актуализация по новому live dump (23.12.2026)

В новом dumpsys bluetooth_manager одновременно присутствуют Current Codec = LHDC V5, active codecSpecific1 = 0x8003 и отдельный раздел A2DP LHDC V5 State с LOW_256 и transmission bitrate field 256000 (256 kbit/s). Конфигурация encoder: 48 kHz, 24 bit, stereo; playback active. История A2DP показывает более раннее 0x8004, затем переход на 0x8003. В отдельных captures 0x8004 соответствовал LOW_320 / 320 kbit/s.

Следовательно, для текущей проверенной сборки при 48 kHz практическая таблица наблюдений уточнена: 0x8003 ↔ LOW_256 / 256 kbit/s; 0x8004 ↔ LOW_320 / 320 kbit/s. Это не доказывает, что выбор 900 отклонён наушниками; в предыдущем capture QTI сам передавал target LOW3, а новый dump подтверждает фактическое состояние 256 kbit/s в отдельном сеансе. Фиксированный режим 900 kbit/s по-прежнему не достигнут.

A2dpOffloadEnabled=true — глобальный флаг и не доказывает hardware offload именно LHDC V5. TXQueue reports zero flushed/dropped/dropouts, one 1440-byte underflow; не связывать это с проблемой качества без отдельного теста. Число 0/2266 из encoder packet counter имеет неустановленную семантику.

Инструменты read-only анализа: [dumpsys parser](../tools/inspect_bt_dump.py), [ELF inspector](../tools/inspect_elf.py), [инструкция](../tools/README.md). Исходный dump и проприетарные бинарники не добавлялись в Git.
