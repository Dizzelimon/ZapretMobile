# ZapretMobile

Мобильный no-root Android-клиент для обхода DPI (Android 10–16 / API 29–36) с автоматической синхронизацией списков доменов и IP-подсетей из официального репозитория [Flowseal/zapret-discord-youtube](https://github.com/Flowseal/zapret-discord-youtube).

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

В репозитории настроен workflow [`.github/workflows/build.yml`](.github/workflows/build.yml): при каждом push в `main` собираются `Release` и `Debug` APK в Artifacts, а при публикации тега `v*` (например, `v1.0.0`) APK автоматически прикрепляются к **GitHub Releases**.
