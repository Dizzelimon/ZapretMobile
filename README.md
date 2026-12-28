<img src="docs/zapretmobile.svg" width="82" height="82" alt="Значок ZapretMobile">

# ZapretMobile

[Скачать APK из последнего релиза](https://github.com/Dizzelimon/ZapretMobile/releases/latest) · Android 10 и новее · ARM64 и ARMv7

Мобильный no-root Android-клиент для обхода DPI (Android 10–16 / API 29–36) с автоматической синхронизацией списков доменов и IP-подсетей из официального репозитория [Flowseal/zapret-discord-youtube](https://github.com/Flowseal/zapret-discord-youtube).

## Проверка видео

Во вкладке «Стратегии» доступны три профиля «Видео». Для проверки самого потока можно добавить временную ссылку Googlevideo на видео. Тестер запрашивает 128 КиБ, измеряет скорость и время ожидания. Ссылку не публикуйте, она действует ограниченное время.

## Архитектура (100% no-root, без `execve()`)

- **Android `VpnService`** — локальный TUN-интерфейс, поддержка Android 14/15/16 (`FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, плитка быстрых настроек `TileService`), split-tunneling по приложениям, кастомный DNS, IPv6, плавное переключение сетей Wi-Fi ↔ Mobile.
- **[heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)** (`libhev-socks5-tunnel.so`) — перенаправляет трафик из TUN-дескриптора в локальный SOCKS5-прокси через JNI.
- **[hufrea/byedpi](https://github.com/hufrea/byedpi) (`ciadpi`)** (`libbyedpi.so` + изолированная `libbyedpi_tester.so`) — выполняет DPI-десинхронизацию на уровне unprivileged-сокетов (TCP Split, TLSRec, Disorder, OOB, DisOOB, Fake TTL, модификация HTTP, UDP Fake, выборочный дроп QUIC UDP/443 с сохранением DNS и голоса Discord).
- Все нативные `.so`-библиотеки собираются через CMake + Android NDK под `arm64-v8a` и `armeabi-v7a` с выравниванием страниц **16 KB** (`-Wl,-z,max-page-size=16384`) для полной совместимости с Android 15/16.

## Основные возможности

- **Синхронизация со списками Flowseal (`FlowsealSyncManager`):**
  - Встроенный срез списков в `assets/flowseal/` для работы сразу из коробки.
  - Автообновление раз в 24 часа через `WorkManager` (опционально только по Wi-Fi) + кнопка ручного обновления с отображением версии, даты и короткого SHA коммита.
  - Использование ETag (`If-None-Match`) на публичном GitHub API, атомарная запись файлов и автоматическая подгрузка полного `.service/ipset-service.txt`.
  - Нормализация списков (очистка `\r`, комментариев, префикса `^` zapret2) и объединение с пользовательскими доменами/исключениями.
- **Автоподбор рабочей стратегии (`StrategyTester`):**
  - Запускает изолированный `libbyedpi_tester.so` на временном локальном порту без разрыва активного VPN.
  - Проверяет реальные TLS-рукопожатия + HTTP-запросы через SOCKS5 к тестовым доменам из Flowseal (или заданным вручную).
  - Показывает прогресс, `%` успеха, среднюю задержку (мс), сортирует пресеты и применяет лучший в 1 клик.
- **Интерфейс:** Kotlin + Jetpack Compose + Material 3, тёмная тема, русский язык (вкладки: Главная, Стратегии, Списки, Логи в реальном времени с копированием).

## Сборка из исходников

### Локально (Linux / macOS / Windows)

```bash
# 1. Подтянуть нативные зависимости (byedpi + патч JNI, hev-socks5-tunnel с подмодулями, ipset-all.txt)
bash scripts/fetch-native-deps.sh
# На Windows (PowerShell):
# .\scripts\fetch-native-deps.ps1

# 2. Собрать APK (требуются JDK 17, Gradle 8.11.1, Android SDK API 36, NDK 27.2.12479018, CMake 3.22.1)
gradle assembleRelease
```

### GitHub Actions

При каждом push в `main` [GitHub Actions](.github/workflows/build.yml) собирает Release и Debug. Перед публикацией проверяются подпись, версия, выравнивание APK и наличие нативных библиотек для обеих архитектур.

Чтобы выпустить версию, обновите `versionName` и `versionCode` в `app/build.gradle.kts`. Отправьте тег, совпадающий с версией APK, или коммит в `main` с точным сообщением вида `Release ZapretMobile v1.1.0`. Успешная сборка добавит APK и `SHA256SUMS.txt` в новый релиз. Файлы уже опубликованных версий сохраняются.

Для обновлений поверх старой установки используйте один и тот же ключ подписи. В GitHub Actions задайте секреты `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` и `KEY_PASSWORD`. Без хранилища ключей сборка использует временную тестовую подпись.
