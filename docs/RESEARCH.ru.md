**Языки**: [English](RESEARCH.md) | [Русский](RESEARCH.ru.md)

# Журнал исследования: LHDC V5 на Redmi Note 12 Pro 4G (sweet)

## 1. Цель и устройство

Исследование проверяло, можно ли получить реальную A2DP-сессию LHDC V5 на конкретном телефоне и прошивке с наушниками OPPO Enco X3s:

- Xiaomi Redmi Note 12 Pro 4G, модель 2209116AG, codename sweet.
- Qualcomm SM7150; board platform в свойствах — sm6150.
- Android 13, SDK 33; HyperOS V816.0.34.0.THGMIXM.
- Наушники: OPPO Enco X3s.

Мы разделяли четыре независимые задачи: доступен ли LHDC V5 в Bluetooth stack; правильно ли audio policy направляет A2DP в загружаемый HAL; выдаёт ли программный энкодер реальные LHDC-пакеты; можно ли согласовать и сохранить конкретное качество, особенно 900 кбит/с. Доказательство одной части не означает доказательства остальных.

## 2. Первый барьер: LHDC V5 не появлялся

В оригинальной Qualcomm Bluetooth QTI-библиотеке была проверка устройства is_support_lhdc5(). На тестируемой сборке она отклоняла product sweet. В обеих библиотеках ARM64 и ARM32 был сделан systemless-патч.

| ABI | Смещение файла | Исходная инструкция | Замена | SHA-256 оригинала | SHA-256 патча |
|---|---:|---|---|---|---|
| ARM64 | 0x48E228 | CSET W0, EQ | MOV W0, #1 | 4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734 | 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14 |
| ARM32 Thumb | 0x2EB9C2 | Последовательность возврата bool | MOVS R0,#1; NOP; NOP | 6c4c024a61c652fed253f435e141498b848c8db52f861011733068f8e1b0948e | a3bc3adb4f7c17917638a3cf4d12a352489fa9c08fd7389b2783c02e435d2dff |

Байты замены ARM64: 20 00 80 52. Байты ARM32 Thumb: 01 20 00 BF 00 BF. Изменяется только булев результат найденной проверки устройства. Патч не добавляет энкодер, HAL или настройку битрейта.

Патчер на ПК сверяет полный SHA-256 исходной библиотеки до записи по фиксированному смещению и SHA-256 результата после изменения. Это намеренный патч для одной сборки, а не универсальный патч Qualcomm.

**Наблюдаемый результат:** после установки whitelist-модуля LHDC V5 появился в UI выбора Bluetooth-кодека. Это подтвердило доступность пункта, но ещё не доказывало, что A2DP-маршрут способен воспроизводить звук.

## 3. Второй барьер: при выборе LHDC не было звука

Собирались дампы audio policy и AudioFlinger. Существенные наблюдения:

- В активном XML аудиополитики был старый модуль a2dp и дублирующие A2DP output-порты/маршруты в primary.
- Legacy-модуль a2dp не загружался на этой прошивке; его handle отображался как 0.
- В телефоне присутствовали QTI Bluetooth Audio policy /vendor/etc/bluetooth_qti_audio_policy_configuration.xml и библиотека QTI HAL audio.bluetooth_qti.default.so.
- QTI policy объявляла модуль bluetooth_qti с PCM A2DP-портами и маршрутами.

Ранняя попытка переместить A2DP-маршруты в primary нарушила вывод звука и в наушники, и в динамик. Ранние версии policy-модуля 1.0.0–1.0.2 также имели неверные диапазоны удаления многострочного XML. Их оставили отключёнными.

Исправленная трансформация QTI policy, сохранённая как v1.0.3 и перенесённая в основной модуль, выполняет systemless:

1. Берёт активный audio_policy_configuration.xml. Файл должен иметь ожидаемую исходную структуру; если прежний audio-policy overlay ещё смонтирован или XML уже изменён, установка останавливается. Установщик не использует backup из каталога другого модуля.
2. Удаляет дублирующие A2DP devicePort из primary.
3. Удаляет соответствующие многострочные самозакрывающиеся A2DP route из primary.
4. Удаляет незагружаемый legacy-модуль a2dp.
5. Один раз подключает штатный vendor XML bluetooth_qti перед закрывающим тегом modules.
6. Проверяет результат, применяет исходный SELinux-контекст и права root:root 0644.

Реальные файлы /vendor и VINTF не изменяются.

**Наблюдаемый результат:** после применения исправленного QTI overlay v1.0.3 звук вернулся в Enco X3s. В дампе policy у bluetooth_qti был ненулевой handle (в одном снимке 34), а AudioFlinger показывал выход Bluetooth A2DP.

## 4. Подтверждение реального программного кодирования LHDC

Маршрут проверяли на нескольких уровнях, а не по одной надписи в Settings:

- Bluetooth dump: codecName LHDC V5, тип кодека 19, 48 кГц, 24 бит, стерео.
- AudioPolicy: bluetooth_qti загружен, Bluetooth A2DP доступен как выход.
- AudioFlinger: активный выход AUDIO_DEVICE_OUT_BLUETOOTH_A2DP. В одном успешном снимке были PCM_24_BIT_PACKED, 48 кГц, стерео, без HAL write errors.
- Logcat: a2dp_vendor_lhdcv5_encoder читал PCM и выдавал закодированные LHDC V5-пакеты.

Это подтвердило работу software LHDC V5 encoder и выдачу пакетов. Это уже не просто название кодека в UI.

Повторяющаяся строка “LHDC not enabled in offload currently” согласуется с программным путём. Поле A2dpOffloadEnabled: true в Bluetooth dump — общий статус службы/адаптера и не доказывает аппаратный offload именно LHDC. В наблюдаемом списке offload-возможностей LHDC не было. Аппаратный offload LHDC не подтверждён.

## 5. Исследование битрейта: что подтверждают скриншоты и дампы

Скриншот настроек разработчика зафиксировал следующие варианты качества LHDC на прошивке:

- минимальная задержка: 256 кбит/с;
- качество соединения: 400 кбит/с;
- баланс качества и соединения: 500/560 кбит/с;
- качество звука: 900 кбит/с;
- лучшее возможное: адаптивный битрейт.

Пункт меню — это запрос/выбор пользователя, а не измерение выхода энкодера. Важнее runtime-поля mCodecSpecific1, quality mode и transmission bitrate из дампа A2DP.

Таблица индексов LHDC V5, использованная для интерпретации codec-specific значения:

| codecSpecific1 | Индекс | Режим | Номинал при 48 кГц |
|---:|---:|---|---:|
| 0x8003 | 3 | LOW_256 | 256 кбит/с |
| 0x8004 | 4 | LOW_320 | 320 кбит/с |
| 0x8005 | 5 | LOW | 400 кбит/с |
| 0x8006 | 6 | MID | 500 кбит/с |
| 0x8007 | 7 | HIGH | 900 кбит/с |
| 0x8008 | 8 | HIGH1 | 1000 кбит/с |
| 0x8009 | 9 | AUTO/adaptive | адаптивный режим, не фиксированная цель |

Это соответствие помогает прочитать codec-specific поле, но runtime-статус энкодера телефона остаётся финальной проверкой. Один индекс без статуса энкодера не является доказательством передаваемого битрейта.

### Ранее полученные попытки до текущего анализа битрейта

| Действие | Выбранный пункт меню | Runtime codec-specific | Состояние энкодера |
|---|---|---:|---|
| Первая попытка фиксированного качества | 900 кбит/с | 0x8003 | LOW_256 / 256000 |
| После перезапуска Bluetooth-службы | попытка 900 | 0x8004 | LOW_320 / 320000 |
| После перезагрузки и повторного подключения | попытка 900, позже UI показал адаптивный режим | 0x8004 | LOW_320 / 320000 |
| Последний немедленный тест после выбора 900 | 900 кбит/с | 0x8003 (запрос и native callback) | LOW_256 / 256000 |

Приоритет кодека `1000000` — не битрейт. Это значение приоритета/переопределения. Эти замеры показывают, почему надпись пункта меню сама по себе не доказывает текущую скорость передачи.
## 6. Неудачный эксперимент: persistent A2DP offload property (не feature flag LHDC)

Отдельный временный эксперимент со свойством выполнял:

~~~sh
resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
~~~

и записывал свойство до/после. Это **не** Xiaomi feature flag `support_lhdc`, а отдельная попытка отключить общий A2DP offload. Она не показала аппаратное кодирование LHDC и не повысила битрейт. Свойство переключало `A2dpOffloadEnabled` в false и ломало маршрутизацию музыки на наушники, поэтому тестовый модуль и его папка удалены. Основной модуль это свойство не меняет.

## 7. Диагностические команды

### Идентификация телефона и прошивки

~~~sh
adb shell getprop ro.product.model
adb shell getprop ro.product.device
adb shell getprop ro.soc.model
adb shell getprop ro.board.platform
adb shell getprop ro.build.version.sdk
adb shell getprop ro.build.version.incremental
~~~

### Аудиополитика и фактический маршрут

~~~sh
adb shell dumpsys media.audio_policy > audio_policy.txt
adb shell dumpsys media.audio_flinger > audio_flinger.txt
adb shell dumpsys media.audio_policy | grep -E 'bluetooth_qti|a2dp|A2DP|Handle:|Available output devices'
adb shell dumpsys media.audio_flinger | grep -E 'BLUETOOTH_A2DP|Output devices:|HAL format:|Sample rate:'
~~~

### Состояние согласованного кодека и энкодера

~~~sh
adb shell dumpsys bluetooth_manager > bluetooth.txt
adb shell dumpsys bluetooth_manager | grep -E 'mCodecConfig:|codecName:|mCodecSpecific1|Current Codec:|LHDC quality mode|LHDC transmission bitrate'
adb logcat -c
# Выбрать фиксированное качество, затем сразу снять журнал во время музыки:
adb logcat -d -v threadtime > lhdc_preference_capture.txt
~~~

Фильтрация лога в Windows CMD:

~~~bat
findstr /I "DevSettingsDashboard BluetoothA2dp setCodecConfigPreference A2dpService A2dpNativeInterface a2dp_vendor_lhdcv5 lhdcv5BT_enc a2dp_vendor_lhdcv5_encoder" lhdc_preference_capture.txt
~~~

Снимки нужно делать сразу после выбора фиксированного качества, пока играет музыка. Переподключение Bluetooth до снимка может заменить запрошенную конфигурацию.

### Свойства offload

~~~sh
adb shell getprop persist.bluetooth.a2dp_offload.disabled
adb shell getprop persist.vendor.qcom.bluetooth.a2dp_offload_cap
~~~

Изменение persistent property — эксперимент, а не read-only диагностика.

### Ограничение команды Android service

На этой сборке Android 13 команда cmd bluetooth_manager help показывает только enable и disable. Команды установки A2DP bitrate в ней нет. Поэтому через этот shell-интерфейс закрепить качество нельзя.

## 8. Выводы и рекомендации по портированию

- Разделяйте видимость кодека, переговоры, audio-policy routing, выход AudioFlinger, выдачу пакетов и битрейт энкодера. Каждая часть требует отдельного доказательства.
- Handle 0 означает, что модуль аудиооборудования не загрузился.
- Нельзя считать XML-разметку или смещения бинарника универсальными.
- Храните оригинальные библиотеки и их хэши; неизвестные исходники отклоняйте.
- Сохраняйте XInclude namespace, SELinux labels и права vendor-файлов.
- Отдельно проверяйте звук через динамик, наушники, повторное подключение Bluetooth и перезагрузку.
- Пункт меню или надпись Hi-Res не подтверждают конкретный битрейт LHDC.

Для нового устройства следуйте [PORTING.ru.md](PORTING.ru.md) и [DEVELOPER.ru.md](DEVELOPER.ru.md).

## 9. Внешние источники

- Savitech LHDC Codec for AOSP, интеграция Android 13: https://gitlab.com/savitech-lhdc/savitech-lhdc-codec-aosp-13.0.0_r2
- Независимая реализация LHDC V5 encoder и таблица индексов качества: https://github.com/WillyBilly06/LHDC-V5-Encoder
- Независимые заметки по Android A2DP codec-specific API (не гарантия vendor-реализации): https://github.com/WillyBilly06/BDK-AUDIO-APP/blob/main/docs/validation/2026-10-20-android-codec-api.md
- Исходник Android 13 A2DP Developer options controller: https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android13-release/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java
- Разъяснение Xiaomi о переключателях кодеков в настройках разработчика: https://www.mi.com/uk/support/article/KA-07821/
- Официальные характеристики OPPO Enco X3s: https://www.oppo.com/en/accessories/enco-x3s/specs/

## 10. Полнота и происхождение

Этот журнал восстановлен по полному экспорту начального диалога, исходным диагностическим файлам, двум ZIP-архивам модулей, дополнительной Bluetooth HCI-трассе, скриншотам и последним замерам битрейта. Это техническая реконструкция с командами и измеренными результатами, а не дословная стенограмма. Новые измерения и изменения нужно добавлять по мере появления доказательств.


## 11. Дополнительные находки из исходного расследования

### Feature flag был необходим, но не являлся финальным исправлением

Первый поиск нашёл runtime-библиотеки LHDC:

~~~sh
adb shell su -c "find /vendor /odm /system /product -iname '*lhdc*' 2>/dev/null"
~~~

Реальный XML оказался в `/product/etc/device_features/sweet.xml`, а не в vendor. Значение `support_lhdc` было false. Поиск `support_lhdc` и `support_lhdc_offload` нашёл только `support_lhdc=false`; второй ключ отсутствовал. После теста systemless feature flag локальный список кодеков расширился: V5, V1, V3 и V2. Но selectable list для Enco X3s всё ещё содержал только SBC/AAC. Поэтому следующим необходимым шагом стал whitelist-патч.

### Почему была важна HCI-трасса

Ответ наушников для LHDC endpoint содержал:

~~~text
00 FF 3A 05 00 00 35 4C 30 16 11 40 00
~~~

Ключевые поля: vendor ID `0x0000053A`, codec ID `0x4C35` и версия `0x11`. Наушники предлагали LHDC V5, телефон запрашивал возможности endpoint. Но ранняя трасса телефона затем показывала настройку SBC и AAC, без `SET_CONFIGURATION` для LHDC. Это сместило поиск с HeyMelody на разбор/allowlist кодека на стороне телефона.

### Выводы по NLSound и HeyMelody

Изученный шаг Vendor Hi-Fi в NLSound менял `support_lhdc_offload`, а не флаг регистрации `support_lhdc`, который у нас был выключен. Код мог изменить существующий `a2dp_lhdc` port, но не создавал его. Общие Bluetooth Improvements не были прямым включателем LHDC V5 для этой модели. Смена региона HeyMelody и сканирование Golden Sound не меняли codec negotiation. Эти подходы не вошли в проверенный модуль.

### Два A2DP-контрола нельзя смешивать

Пункт Developer options для отключения аппаратной разгрузки Bluetooth A2DP не дал полезного результата по LHDC; ранний Bluetooth dump продолжал показывать `A2dpOffloadEnabled: true`. Отдельный Magisk-тест свойства `persist.bluetooth.a2dp_offload.disabled=true` действительно переключил общий статус в false, но после этого перестал идти музыкальный звук с телефона на наушники. Возврат свойства в false восстановил воспроизведение. Не переносите этот property-тест в модуль и не считайте его необходимым условием программного LHDC.

### Последний немедленный тест выбора 900 кбит/с (21 декабря 2026)

При подключённых Enco X3s пользователь выбрал пункт Developer options «900 кбит/с» во время воспроизведения и сразу снял Bluetooth dump и отфильтрованный logcat. В публичном журнале оставлены только важные значения и выводы — полные диагностические файлы сюда не включаются.

Главное: **вызов A2DP preference API действительно состоялся**. В 18:28:20.100 появляется `BluetoothA2dp.setCodecConfigPreference()`; в 18:28:20.103 `A2dpService` записывает полученную конфигурацию; в 18:28:20.106 виден native/JNI вызов. Это исправляет прежнее утверждение, что вызов API не был обнаружен.

Но переданная конфигурация содержала:
- LHDC V5, codec type 19;
- `mCodecPriority=1000000` (приоритет, не битрейт);
- sample rate и bits per sample = NONE, stereo;
- `mCodecSpecific1=32771 (0x8003)`;
- `mCodecSpecific2=49152 (0xC000)`, смысл которого отдельно не декодирован.

Используемая таблица индексов LHDC V5 сопоставляет `0x8003` индексу 3 / LOW_256, а индексу 7 / HIGH — 900 кбит/с. В запросе значения `0x8007` не было.

Через несколько миллисекунд vendor-парсер сообщил peer min/max bitrate (64 и 1000 кбит/с) и вывел `final quality mode(0x07) = HIGH (900 Kbps)`. Эту промежуточную строку нельзя считать доказательством активного потока: в той же последовательности native stack выводит результирующую конфигурацию с `codec_specific_1=32771`, а callback возвращает то же `0x8003`. Bluetooth dump после запроса также показывает:
- `mIsPlaying: true`, LHDC V5, 48 кГц / 24 бит / stereo;
- `mCodecSpecific1=0x8003`, `mCodecSpecific2=0xC000`;
- статус энкодера `LOW_256`, transmission bitrate `256000` бит/с;
- ожидаемое и фактическое количество прочитанных PCM-сэмплов/байтов совпадает, счётчики flush/dropout/underflow A2DP TxQueue равны нулю.

Самый обоснованный вывод: **выбор пункта 900 кбит/с вызвал preference API, но Bluetooth-служба получила и затем вернула конфигурацию LOW_256; работающий поток на 900 кбит/с не получен**. Строка vendor-парсера HIGH/900 — промежуточный результат анализа возможностей/конфигурации, а не измеренный битрейт энкодера. Почему видимый пункт меню породил `0x8003`, пока неизвестно: причина может быть в OEM-маппинге Developer options или в преобразовании параметров внутри vendor codec-config parser. Пока нельзя уверенно обвинить какой-либо один слой.

Ранее проверенная маршрутизация остаётся рабочей: QTI audio-policy и Bluetooth A2DP playback функционировали. Общий `A2dpOffloadEnabled: true` не означает, что именно LHDC идёт через аппаратный offload. LHDC-специфические сообщения соответствуют программному пути. Последний фильтрованный logcat не включал низкоуровневые теги `lhdcv5BT_enc` / encoder, поэтому вызов установки битрейта внутри энкодера в этом тесте не записан. Главным подтверждением остаётся runtime-статус энкодера в Bluetooth dump.
### Почему выбор кодека в Developer options сбрасывается

Реализация AOSP-контроллера A2DP Developer options не сохраняет выбранную конфигурацию в постоянное хранилище: при подключении Bluetooth-службы она заново инициализирует временное состояние из текущей согласованной конфигурации. Новый logcat подтвердил, что Settings действительно вызвал `BluetoothA2dp.setCodecConfigPreference()`, но в этом тесте отправил `0x8003`, а не `0x8007`. Теперь нужно выяснить, почему видимый пункт 900 кбит/с породил запрос `0x8003`, а затем проверить фактическую настройку энкодера после native callback.

В Android Bluetooth API вызов `setCodecConfigPreference()` помечен как hidden/System API и защищён разрешениями `BLUETOOTH_CONNECT` и `BLUETOOTH_PRIVILEGED` (либо подходящей ассоциацией Companion Device Manager). Поэтому обычное стороннее приложение или простой ADB shell не могут гарантированно вызвать его. Механизм постоянного сохранения мы пока не добавляли. Прежде чем закреплять значение, нужно разобраться с неправильным payload и доказать, что vendor stack действительно принимает 900 кбит/с.

Ссылки на исходники AOSP: [контроллер A2DP Developer options](https://android.googlesource.com/platform/packages/apps/Settings/%2B/fdb5a1ce2a428a5ccd789b35fd79aee30bd4d98d/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java) и [BluetoothA2dp.setCodecConfigPreference API](https://android.googlesource.com/platform/packages/modules/Bluetooth/%2B/57b823f4f7/framework/java/android/bluetooth/BluetoothA2dp.java).


### Что говорит AOSP-путь о ручной установке качества

В одном из предыдущих замеров после повторного подключения запись LHDC V5 в `mCodecsSelectableCapabilities` содержала codec type 19, 48 кГц / 24 бит / stereo и `mCodecSpecific1=0x8004`. Последний немедленный тест выбора 900 информативнее: в нём видны payload Settings и native callback, оба со значением `0x8003`.

В AOSP-реализации `BluetoothCodecStatus.isCodecConfigSelectable()` проверяются тип кодека, частота дискретизации, разрядность и каналы. `codecSpecific1..4` этим Java-предикатом не сравниваются. Затем `A2dpCodecConfig.setCodecConfigPreference()` передаёт прошедшую проверку конфигурацию в native A2DP stack. Следовательно, запрос с тем же LHDC V5 / 48 кГц / 24 бит / stereo, но с `codecSpecific1=0x8007`, теоретически может пройти именно Java-проверку. Это **не** доказывает, что Qualcomm native stack, Savitech encoder и наушники примут и сохранят 900 кбит/с.

Важное ограничение: `BluetoothA2dp.setCodecConfigPreference()` — скрытый/System API, для которого требуется `BLUETOOTH_CONNECT` и `BLUETOOTH_PRIVILEGED` либо допустимая ассоциация Companion Device Manager. Поэтому простой ADB shell не является надёжным способом вызвать тот же API от имени приложения Settings.

Следующий безопасный шаг — выяснить, почему Settings отправляет `0x8003` при выборе 900 кбит/с. Только после этого имеет смысл отдельно тестировать запрос `0x8007`, сохраняя остальные поля, и проверять как native read-back, так и фактический статус энкодера. Один read-back `0x8007` ещё не доказывает устойчивую передачу `HIGH / 900000`.

Источники AOSP: [BluetoothCodecStatus.isCodecConfigSelectable](https://android.googlesource.com/platform/frameworks/base/%2B/a890d7b328dc436999d7de4f8a1dc3337b5c7944/core/java/android/bluetooth/BluetoothCodecStatus.java), [A2dpCodecConfig.setCodecConfigPreference](https://android.googlesource.com/platform/packages/modules/Bluetooth/%2B/43ebbf5565851af3e0de28b2089af7c98ad07c65/android/app/src/com/android/bluetooth/a2dp/A2dpCodecConfig.java), [Developer Options controller](https://android.googlesource.com/platform/packages/apps/Settings/%2B/android12-release/src/com/android/settings/development/bluetooth/AbstractBluetoothDialogPreferenceController.java), [BluetoothA2dp API permissions](https://android.googlesource.com/platform/packages/modules/Bluetooth/%2B/refs/heads/main/framework/java/android/bluetooth/BluetoothA2dp.java).

### Почему мы не добавили принудительный bitrate service

В encoder-библиотеке есть функции `lhdcv5BT_set_bitrate`, `lhdcv5BT_get_bitrate`, а в Bluetooth stack есть ссылки на `lhdcv5BT_get_handle`. Setter принимает живой encoder handle и индекс качества; жизненный цикл handle и вызываемый интерфейс именно в этой vendor-сборке пока не проверены. Вызов с угаданным указателем или слепой патч поля конфигурации может уронить Bluetooth или рассогласовать конфигурации телефона и наушников.

Android API `BluetoothA2dp.setCodecConfigPreference()` скрыт/помечен System API и защищён `BLUETOOTH_CONNECT` и `BLUETOOTH_PRIVILEGED` либо допустимой ассоциацией Companion Device Manager. Обычное приложение или простой ADB shell не получают это право автоматически. Сам вызов из Developer options в последнем тесте уже подтверждён; теперь нужно исследовать, почему видимый выбор 900 приводит к payload `0x8003`, а не `0x8007`.

### Текущее состояние для переноса контекста

- Исправление 1: overlay `support_lhdc=true` — включён в основной модуль.
- Исправление 2: Qualcomm whitelist ARM32/ARM64 — включён.
- Исправление 3: исправленная QTI AudioPolicy маршрутизация — включена; звук в Bluetooth-наушниках работает.
- Исправление 4: фиксированный битрейт — не решён; последний runtime-замер 256 кбит/с, предыдущие подключения показывали 320 кбит/с; устойчивой передачи на 900 кбит/с не доказано. Новый тест подтвердил вызов preference API, но payload и native callback содержали `0x8003`.
- Старый offload-property service и ранние сломанные ZIP аудиополитики должны оставаться отключёнными/неиспользуемыми.
