![torrclient-rs](top_client.jpg)

# torrclient-rs

[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Android](https://img.shields.io/badge/Android-minSdk%2024-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Compose](https://img.shields.io/badge/Jetpack-Compose-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Rust core](https://img.shields.io/badge/Rust%20core-UniFFI-B7410E?logo=rust&logoColor=white)](https://github.com/Fartmaster14/torrserver-rs)
[![Android TV](https://img.shields.io/badge/Android%20TV-D--pad%20UI-34A853?logo=androidtv&logoColor=white)](https://developer.android.com/training/tv)

**torrclient-rs** — Android и Android TV клиент для [`torrserver-rs`](https://github.com/Fartmaster14/torrserver-rs):
торрент-библиотека, постеры TMDB, предзагрузка и воспроизведение через внешние плееры,
встроенный локальный сервер на Rust-ядре и поддержка удалённых TorrServer-инстансов.

Клиент двухмодульный:

- **`:app`** — тонкий UI-клиент (Compose, Material 3 для телефонов и `tv-material` для ТВ).
  Не содержит нативных библиотек Rust/JNA.
- **`:server-app`** — companion-приложение (`com.torrclient.rs.server`), которое держит
  `TorrServerService` в отдельном процессе, загружает `libtorrserver_core.so` через UniFFI
  и общается с `:app` по signature-protected `Messenger` IPC.

---

## Основные возможности

- **Библиотека торрентов:** список торрентов с прогрессом, статусом, скоростями, пирами и
  файлами; постеры из TMDB с прозрачным fallback на зеркало `imagetmdb.com` и
  сгенерированные заглушки.
- **Предзагрузка и воспроизведение:** выбор файла, возобновление с сохранённого `timecode`,
  прогресс предзагрузки по `/cache`, отмена без запуска плеера, запуск во внешнем плеере.
- **Kodi 22+:** M3U-плейлисты `/playlist/{name}.m3u?hash=...&index=...` для многофайловых
  раздач и внешних субтитров `.srt`/`.ass` (переключается в настройках).
- **Lampa и magnet-ссылки:** обработка `magnet:` и `content://` `.torrent`, режимы
  «Играть» (без сохранения в библиотеку) и «Добавить и играть».
- **Локальный сервер:** запуск/остановка companion-сервиса, автозапуск после загрузки,
  keep-alive через Battery Optimization, Accessibility Service или root.
- **Удалённые профили:** несколько серверов, HTTP Basic Auth, опциональный TLS
  certificate pinning (TOFU SHA-256), пароли шифруются через Android Keystore (AES-GCM).
- **Android TV:** D-pad-ориентированный интерфейс, верхний pill-бар, правые docked-панели,
  домашняя лента `PreviewChannel` + `WatchNext`, локальный `PosterContentProvider`.
- **Устойчивость:** `AuthGuardState` останавливает опрос при `401`/`429` (защита от
  блокировки IP), 16 KiB page alignment для нативных библиотек, `extractNativeLibs="false"`.

---

## Архитектура

```text
torrclient-rs/
├── app/                             # thin client: UI, Room, DataStore, API-клиент
│   └── src/main/java/com/torrclient/rs/
│       ├── ui/                      # Compose: tv/ (tv-material), mobile/ (Material 3)
│       ├── core/                    # сеть, профили, плееры, установка companion, постеры
│       ├── data/                    # Room, репозитории, polling
│       └── tvhome/                  # PreviewChannel, WatchNext, PosterContentProvider
├── server-app/                      # companion APK с Rust-ядром в отдельном процессе
│   └── src/
│       ├── main/java/.../server/     # TorrServerService, IPC, keep-alive, ServerPrefs
│       ├── stub/java/               # StubServerEngine (useRustCore=false)
│       └── rust/java/               # UniFfiServerEngine (useRustCore=true)
├── gradle/rust-sdk.gradle.kts        # подключение dist/android/ или SDK из релиза
└── private-release/                 # workflow приватной сборки релизов
```

`:app` и `:server-app` связываются через `com.torrclient.rs.permission.CONTROL_SERVER`
(`protectionLevel="signature"`), поэтому оба APK должны быть подписаны одним ключом.
Companion-сервер доставляется и обновляется через `PackageInstaller` по
`server-manifest.json`, который публикуется вместе с релизом.

---

## Требования

- **JDK 21**
- **Android SDK** с platform `37.1` (compileSdk), build-tools
- **just** (опционально, для готовых рецептов)
- Для сборки с нативным ядром — пакет Rust SDK `dist/android/` из `torrserver-rs`
  (директория или `torrserver-android-sdk.zip`)

`local.properties` (не коммитится):

```properties
sdk.dir=C\:\\path\\to\\Android\\Sdk
# опционально: путь к SDK torrserver-rs
torrserver.sdk.dir=..\\torrserver-rs\\dist\\android
```

---

## Сборка и тесты

```powershell
# unit-тесты + debug APK (stub, без Rust/NDK)
just check

# unit-тесты + debug APK + нативное Rust-ядро + проверка APK
just check-rust

# release APK с R8 и проверкой 16 KiB alignment
just assemble-release
```

Без `just`:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug `
  :server-app:testDebugUnitTest :server-app:assembleDebug -PuseRustCore=false
```

### Rust-ядро

По умолчанию `useRustCore=false` и используется `StubServerEngine`. Для реального ядра:

```powershell
.\gradlew.bat :server-app:assembleDebug :server-app:verifyApkNativeLibs `
  -PuseRustCore=true -PtorrserverSdkDir=..\torrserver-rs\dist\android
```

Можно взять закреплённый публичный SDK из GitHub Release `torrserver-rs`
(скачивание с проверкой SHA-256):

```powershell
.\gradlew.bat :server-app:fetchRustAndroidSdk
.\gradlew.bat :server-app:assembleDebug :server-app:verifyApkNativeLibs `
  -PuseRustCore=true -PtorrserverSdkDir=release
```

Версия SDK задаётся в `gradle.properties` (`torrserverSdkVersion`) или через
`-PtorrserverSdkVersion=<version>`.

---

## Технологический стек

| Слой | Технологии |
|---|---|
| Язык | Kotlin 2.4, корутины и Flow |
| UI | Jetpack Compose, Material 3, `androidx.tv:tv-material` |
| Сеть | OkHttp 5, `kotlinx.serialization` |
| Хранение | Room 3 (KSP), DataStore Preferences, Android Keystore |
| Изображения | Coil 3 + OkHttp |
| Фон и TV Home | WorkManager, `androidx.tvprovider` |
| DI | Ручной `AppContainer` |
| Rust-ядро | `torrserver-rs` через UniFFI (`libtorrserver_core.so`), JNA `@aar` |
| Сборка | Gradle 9.8.2, AGP 9.5.3 (встроенный Kotlin) |

`minSdk = 24`, `targetSdk = 35`, `compileSdk = 37.1`.

---

## Поддерживаемые плееры

Внешний запуск через `Intent.ACTION_VIEW`: Vimu, MPV, VLC, MX Player, Nova и системный
плеер. Для Kodi 22+ используется M3U-плейлист с корректными индексами файлов и субтитров.

---

## Релизы

Готовые APK публикуются на странице
[Releases](https://github.com/Fartmaster14/torrclient-rs/releases).

Сборка релизов выполняется в приватном репозитории-оркестраторе: публичные исходники
клонируются, SDK `torrserver-rs` и подписанные APK собираются в приватном
репозитории-оркестраторе, а в публичный релиз попадают только готовые артефакты
и `SHA256SUMS.txt`.

---

## Благодарности

- **[torrserver-rs](https://github.com/Fartmaster14/torrserver-rs)** и **[YouROK / TorrServer](https://github.com/YouROK/TorrServer)** —
  серверная часть, HTTP API и идея экосистемы.
- **[rqbit (`librqbit`)](https://github.com/ikatson/rqbit)** — BitTorrent-движок, лежащий в основе сервера.
- Авторам открытых библиотек: Jetpack Compose, AndroidX, OkHttp, Room, Coil, Kotlinx.
