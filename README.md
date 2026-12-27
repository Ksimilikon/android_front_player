# Dream Player — Android
Данный проект полностью написан через ИИ-инструменты. 

Android-фронтенд для ядра [rs_dream_player](../rs_dream_player) (Kotlin + Jetpack Compose).
Функционально повторяет TUI ядра: плейлисты, очередь, песня, редакторы, импорт / экспорт.

## Сборка

Нужно: JDK 17+, Android SDK (`sdk.dir` в `local.properties`), NDK, Rust с таргетами
`aarch64-linux-android` / `x86_64-linux-android`, `cargo-ndk`.

```sh
./gradlew :app:assembleDebug        # ядро собирается cargo-ndk автоматически
./gradlew :app:installDebug
./gradlew testDebugUnitTest
```

Для сборки пары APK выберите режим запуска скрипта.

```sh
./release-build-apks.sh    # два Release APK, с модом yt-dlp и без модов
./debug-build-apks.sh      # два Debug APK, с модом yt-dlp и без модов
```

Скрипт сохраняет оба файла в `app/build/outputs/apk/` с суффиксами
`-with-mods.apk` и `-without-mods.apk`. Режим и версия указаны в имени каждого файла.

Настройки (`gradle.properties` / `local.properties`): `dream.core.dir` — путь к ядру,
`dream.abis` — ABI для `.so`, `dream.ndk.dir`, `dream.cargo`.

Kotlin-контракт JNI (`core/ffi/.../Native.kt`, `Types.kt`) — копия
`rs_dream_player/bindings/android`; сборка падает, если они разошлись
(`./gradlew :core:ffi:syncCoreBindings` копирует заново).

## Язык приложения

В разделе «Настройки → Язык» можно выбрать системный язык, один из встроенных
переводов или загрузить свой. При системном выборе для русского используется
«Русский», для остальных языков — English.

Возьмите за образец [Русский.json](lib/common/src/main/assets/languages/Русский.json)
или [English.json](lib/common/src/main/assets/languages/English.json). Сохраните
копию под новым именем в UTF-8 (до 512 КиБ). Имя файла без расширения отображается
в списке языков. Переводите значения строк, сохраняя ключи и подстановки
`{0}`, `{1}` и т. д. Для пропущенных ключей используется английский перевод.
Загруженный файл сохраняется в приложении и сразу выбирается. Повторная загрузка
файла с тем же именем обновляет пользовательский перевод.

## Встроенные моды

По умолчанию debug и release собираются без модов. Чтобы добавить встроенный
yt-dlp, передайте флаг Gradle при сборке:

```sh
./gradlew :app:assembleRelease -Pdream.withMods=true
```

Для этого варианта рядом с Android-проектом нужны `../rs_dream_player`
с подсистемой `modding` и `../rs_mod_ytdlp`. Путь к моду можно задать через
`dream.mod.ytdlp.dir`. Мод и JNI ядра статически входят в `libdream_player.so`.
APK также включает Android-сборки Python, yt-dlp и FFmpeg.

В меню откройте «Моды», прочитайте описание и включите нужный мод. В меню
появится пункт «YouTube», открывающий вкладку поиска и загрузки. Приложение запоминает включённые моды
между запусками. Состав модов задаётся при сборке APK.

## Синхронизация между устройствами

Вкладка «Синхронизация» (меню настроек): двусторонняя синхронизация, приём, отправка
выбранного во «Экспорте». Протокол, сопряжение и шифрование — в ядре (`con_*`, `sync_*`),
приложение только переносит байты по TCP (порт 47800):

- «Ждать подключения» — та же Wi-Fi сеть, или ПК по USB: в TUI `:sync adb` (`adb forward`);
- «Подключиться по адресу» — к устройству, которое ждёт (с ПК: `:sync adb listen` + `127.0.0.1`);
- «Создать точку доступа» / «Подключиться к точке доступа» — локальная точка доступа
  без интернета; подключение к ней автоматически на Android 10+.
- «USB-кабель» — без режима отладки (Android Open Accessory): в TUI `:sync usb`, телефон
  предложит открыть Dream Player. На Linux TUI нужен доступ к USB-устройству (udev-правило,
  см. HELP в TUI).

## Модули

| модуль | что внутри |
|---|---|
| `:core:ffi` | JNI-контракт + `libdream_player.so` (cargo-ndk) |
| `:core:model` | доменные модели (Track, Playlist, Queue, PlaybackState…) |
| `:core:data` | DreamCore: библиотека, плеер (очередь, автопереход), импорт / экспорт |
| `:core:playback` | MediaSessionService: фон, уведомление, экран блокировки, аудиофокус |
| `:lib:common` | форматирование, поиск по трекам, перемещения в списках |
| `:lib:covers` | загрузка обложек (файл или встроенная в теги), кэш |
| `:ui:kit` | тема, единый список, плашка, панель плеера, вертикальный ползунок, формы |
| `:feature:*` | вкладки: playlists, queue, song, editor, meta, exchange (импорт, экспорт, синхронизация), logs, settings (шторка) |
| `:app` | хост вкладок (пейджер), корневой экран, Activity, разрешения |
| `build-logic` | convention-плагины Gradle и задача cargo-ndk |
