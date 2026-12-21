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

1. Берёт активный audio_policy_configuration.xml или исходную копию из backup старого policy-модуля, если его overlay ещё смонтирован.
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

| Снимок | Выбранный UI-пункт | Runtime codec-specific | Состояние энкодера |
|---|---|---:|---|
| after900_* | 900 кбит/с | 0x8003 | LOW_256 / 256000 |
| negotiate900_* после перезапуска Bluetooth | попытка 900 | 0x8004 | LOW_320 / 320000 |
| 900reboot_* после перезагрузки и подключения | попытка 900, позже UI вернулся на адаптивное | 0x8004 | LOW_320 / 320000 |

В раннем after900 приоритет кодека был 1000000. Это поле codec priority, а не битрейт 1 Мбит/с. После перезапуска Bluetooth приоритет был 20001 — обычный приоритет LHDC V5, а качество при этом было LOW_320.

Скриншоты уточнили подписи реальных вариантов, но ни в одном ранее рассмотренном runtime-состоянии одновременно не было codecSpecific1=0x8007 и HIGH / 900000 в статусе энкодера. Значит, работающая сессия 900 кбит/с не была доказана. Почему запрос UI не отражался, пока неизвестно: UI может не отправлять ожидаемое vendor-стеку значение; переподключение может восстановить согласованный default; стек или наушники могут ограничивать режим; либо vendor-энкодер ограничивает варианты. Нельзя вслепую записывать 0x8007 в память или файл: это может рассогласовать ожидания телефона и наушников.

Последние файлы lhdc_900_apply.txt и lhdc_900_now.txt уже разобраны в разделе 11 ниже.

## 6. Эксперимент с offload-свойством

Третий экспериментальный модуль lhdc_flag_test выполнял:

~~~sh
resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
~~~

и записывал свойство до/после. Нет доказательств, что это включило аппаратный LHDC offload или повысило битрейт. Этот эксперимент впоследствии удалён из обычного модуля: он менял A2dpOffloadEnabled на false и ломал маршрутизацию музыки в наушники. Текущий модуль не меняет это свойство.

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
adb logcat -d -v threadtime > lhdc_apply_logcat.txt
~~~

Фильтрация лога в Windows CMD:

~~~bat
findstr /I "setCodecConfigPreference A2dpService A2dpCodecConfig codecSpecific LHDC" lhdc_apply_logcat.txt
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

### Последний замер битрейта (21 декабря 2026)

Последний `lhdc_900_now.txt` показывал подключённую и воспроизводящую музыку сессию LHDC V5 при 48 кГц / 24 бит / stereo, но применённое значение `mCodecSpecific1` было 32771 (`0x8003`), а энкодер сообщил `LOW_256` / `256000` бит/с. Приоритет кодека равнялся 1000000; это не битрейт передачи. В дампе также было `A2dpOffloadEnabled: true`.

Связанный `lhdc_900_apply.txt` содержал повторяющиеся сообщения `LHDC not enabled in offload currently` и работу программного энкодера: интервал 20 мс, 4 кадра за итерацию, чтение PCM и выдачу пакетов (например, пакет длиной 648 байт). В журнале нет вызова `setCodecConfigPreference` и конфигурации `0x8007`. Следовательно, вместе эти файлы подтверждают работу программного LHDC encoder на 256 кбит/с, а не сессию 900 кбит/с.

В предыдущих замерах встречались `0x8003 / LOW_256 / 256000` и `0x8004 / LOW_320 / 320000`. Ни один из предоставленных снимков не показывает одновременно `0x8007` и `HIGH / 900000`.

### Почему выбор кодека в Developer options сбрасывается

В AOSP-контроллере A2DP Developer options прямо указано, что выбранная настройка кодека **не сохраняется в постоянном хранилище**. Когда пользователь выбирает качество, Settings формирует codec config и вызывает `BluetoothA2dp.setCodecConfigPreference()`, после чего оптимистично обновляет отображаемый пункт. При повторном подключении Bluetooth-службы контроллер снова читает фактически согласованную конфигурацию и обновляет UI по её значению. Это объясняет, почему выбор временный и может сбрасываться после переподключения службы или перезагрузки. Но это само по себе не объясняет, почему выбранные 900 кбит/с превращаются в 256/320: для этого нужно проследить точное запрошенное значение и конфигурацию, применённую vendor stack.

В Android Bluetooth API вызов `setCodecConfigPreference()` помечен как hidden/System API и защищён разрешениями `BLUETOOTH_CONNECT` и `BLUETOOTH_PRIVILEGED` (либо подходящей ассоциацией Companion Device Manager). Поэтому обычное стороннее приложение или простой ADB shell не могут гарантированно вызвать его. В текущий Magisk-модуль мы ещё не добавляли механизм сохранения/повторной отправки настройки; следующая задача — проследить запрос Settings через Android Bluetooth service и native stack, после чего найти безопасный системный способ повторно применять предпочтение при каждом подключении.

Ссылки на исходники AOSP: [контроллер A2DP Developer options](https://android.googlesource.com/platform/packages/apps/Settings/%2B/fdb5a1ce2a428a5ccd789b35fd79aee30bd4d98d/src/com/android/settings/development/AbstractBluetoothA2dpPreferenceController.java) и [BluetoothA2dp.setCodecConfigPreference API](https://android.googlesource.com/platform/packages/modules/Bluetooth/%2B/57b823f4f7/framework/java/android/bluetooth/BluetoothA2dp.java).

### Почему мы не добавили принудительный bitrate service

В encoder-библиотеке есть функции `lhdcv5BT_set_bitrate`, `lhdcv5BT_get_bitrate`, а в Bluetooth stack есть ссылки на `lhdcv5BT_get_handle`. Setter принимает живой encoder handle и индекс качества; жизненный цикл handle и вызываемый интерфейс именно в этой vendor-сборке пока не проверены. Вызов с угаданным указателем или слепой патч поля конфигурации может уронить Bluetooth или рассогласовать конфигурации телефона и наушников.

Android API `BluetoothA2dp.setCodecConfigPreference()` скрыт/помечен System API и требует `BLUETOOTH_PRIVILEGED`. Обычное приложение или простой ADB shell не получают это право автоматически. Следующий шаг — проследить запрос из Developer options по цепочке Android Settings → Bluetooth service → native codec config и найти место, где значение 900 превращается в 256/320. Только после этого имеет смысл реализовывать постоянную политику битрейта.

### Текущее состояние для переноса контекста

- Исправление 1: overlay `support_lhdc=true` — включён в основной модуль.
- Исправление 2: Qualcomm whitelist ARM32/ARM64 — включён.
- Исправление 3: исправленная QTI AudioPolicy маршрутизация — включена; звук в Bluetooth-наушниках работает.
- Исправление 4: фиксированный битрейт — не решён; последний замер 256 кбит/с, предыдущий 320 кбит/с; доказательств 900 кбит/с нет.
- Старый offload-property service и ранние сломанные ZIP аудиополитики должны оставаться отключёнными/неиспользуемыми.
