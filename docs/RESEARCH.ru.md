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

- `displayPreference()` вручную создаёт пять пунктов в таком порядке: 256, 400, 500/560, 900 кбит/с и последний вариант best/adaptive.
- `writeConfigurationValues()` вызывает `findIndexOfValue()`, использует возвращённую **позицию пункта меню** (0–4) как индекс качества LHDC и добавляет `0x8000`. Поэтому четвёртый пункт (900 кбит/с, позиция 3) отправляется как `0x8003`. Это совпадает с ранее снятым Bluetooth-запросом и режимом энкодера LOW_256.
- `BluetoothA2dpConfigStore.setLhdcSpecificValue()` сохраняет это целое число, а `createCodecConfig()` без преобразования передаёт его в `BluetoothCodecConfig.Builder.setCodecSpecific1()` для LHDC codec types. В этом config-store классе дополнительного преобразования нет.
- `getCurrentA2dpSettingIndex()` читает младший байт `codecSpecific1`, но все значения выше 4 ограничивает пунктом меню 4. Поэтому будущая конфигурация `0x8007` отображалась бы как последний пункт меню, а не как строка 900 кбит/с.

Это подтверждает, что прямое и обратное преобразования в Settings-контроллере не соответствуют таблице индексов качества LHDC. Точные значения и порядок массивов `bluetooth_a2dp_codec_lhdc_playback_quality_values` и summaries ещё не извлечены из `resources.arsc`; одни ID ресурсов не раскрывают их содержимое. Перед подготовкой исправления нужно проверить сами массивы. Settings APK пока не изменялся и не переподписывался.

В AOSP Android 13 у `IBluetoothA2dp.aidl` метод `setCodecConfigPreference` помечен разрешениями `BLUETOOTH_CONNECT` и `BLUETOOTH_PRIVILEGED`. Фактическое состояние разрешений в целевой прошивке ещё нужно проверить; нельзя считать, что обычный shell или стороннее приложение может вызвать этот метод.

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
