# snapper-tun — Architecture & Constraints

## Метаданные проекта
- Репозиторий / `rootProject.name`: `snapper-tun`
- Имя приложения (`app_name`): `Snapper`
- Package / `applicationId` / `namespace`: `dev.<ник>.snapper`
- Целевая платформа: Android без root, Kotlin, Jetpack Compose, Material 3
- `minSdk = 29` (нужен `ConnectivityManager.getConnectionOwnerUid()`)

## Цель проекта
Android-приложение для раздельной маршрутизации трафика (split tunneling):
- Весь трафик перехватывается в локальный TUN-интерфейс через `VpnService`.
- Выбранные пользователем приложения (`package_name`) и домены (`domain_suffix`) направляются в локальный SOCKS5-upstream (`usque`, `127.0.0.1:1080`).
- Опциональные профили точечного Smart DNS (`DoT` / `DoH`) резолвят только указанные `domain_suffix` напрямую (мимо `warp` и без переключения глобального «Частного DNS» Android) и удерживают их трафик в `direct` впереди правил `warp`.
- Весь остальной трафик идёт напрямую (`direct`).

## Целевой стек и зависимости
- UI: Jetpack Compose + Material 3 (строгий, минималистичный, функциональный интерфейс без декоративных градиентов и лишнего визуального шума).
- Ядро маршрутизации: `sing-box 1.14.13` (`app/libs/libbox.aar`).
- Локальный upstream-клиент: `usque` в режиме SOCKS5 на `127.0.0.1:1080` (переключатель транспорта `HTTP/3 ↔ HTTP/2`, настраиваемый SNI по умолчанию `yandex.ru`, конфиг в приватном `filesDir/usque/config.json` с правами `0600`).
- Хранилище: DataStore Preferences + `kotlinx.serialization` (`selectedPackages`, `customDomains`, пресеты, транспорт и SNI `usque`, профили `SmartDnsProfile` и кэш внешнего HTTPS-каталога `catalog/smart-dns.json` без зашитых сторонних серверов в Kotlin).
- Обновление приложения: ручная проверка GitHub Releases текущего репозитория (`SnrTease/snapper-tun`), скачивание `.apk` строго по HTTPS с ручным обходом редиректов (до 5 шагов), потоковым SHA-256 и атомарным `.part` файлом в `cacheDir/updates/`.
- Тесты: JUnit 4/5 на обычной JVM (без Robolectric там, где можно обойтись чистым Kotlin/JDK).

## Структура пакетов (`dev.<ник>.snapper`)
- `vpn/` — `SplitTunnelVpnService` (foreground `VpnService`, lifecycle, `onRevoke()`, Always-on VPN, защита от петель маршрутизации).
- `core/` — `CoreController` (интерфейс + реализация поверх `libbox.aar` либо `StubCoreController`), `UsqueController`, `TraceChecker` (`cdn-cgi/trace` + проверка загрузки `>= 100 КБ`), `SmartDnsChecker` (прямая DNS wireformat-проверка `DoT`/`DoH`), `DomainCaptureBuffer`, `HttpsRedirectClient`, `AppUpdater` (GitHub Releases SemVer, SHA-256, загрузка APK).
- `config/` — `ConfigBuilder` (JSON для `sing-box 1.14.13`), `DomainNormalizer` (`java.net.URI` + `java.net.IDN`), `SmartDnsParser` (чистый JVM-парсер/валидатор `DoT`/`DoH`), `Presets`.
- `data/` — `RuleRepository` (DataStore), `WarpSettingsRepository` (транспорт `usque` `HTTP/3 ↔ HTTP/2` и SNI), `SmartDnsRepository` (профили `SmartDnsProfile`), `SmartDnsCatalog` / `SmartDnsCatalogRepository` (внешний HTTPS-каталог `catalog/smart-dns.json` и DataStore-кэш), `AppCatalogProvider` (список приложений с `INTERNET` через `<queries>`).
- `ui/` — главный экран (тумблер, статус, trace и загрузка `128 КБ`, карточка оптимизации батареи, карточка «О приложении и обновления»), экран `WARP` (`HTTP/3 ↔ HTTP/2`, SNI, регистрация/импорт `config.json`), экран `Smart DNS` (ручной каталог, профили `DoT`/`DoH`, проверка доступности, привязка доменов), экран выбора приложений, экран доменов и пресетов (`YouTube` для WARP), экран «Поймать домены» (цель: WARP или профиль Smart DNS), `QuickSettingsTileService`.

## Жёсткие ограничения и запреты
1. Схема `sing-box 1.14.13` — НЕ использовать устаревшие поля:
   - ЗАПРЕЩЕНО `inbound.sniff` — использовать правило `{ "action": "sniff" }`.
   - ЗАПРЕЩЕНО outbound типа `dns` — использовать правило `{ "protocol": "dns", "action": "hijack-dns" }`.
   - ЗАПРЕЩЕНО `package_name` внутри `dns.rules` (системный DNS уходит от `netd`; `package_name` работает только в `route.rules`). Точечный Smart DNS маршрутизируется строго по `domain_suffix`.
   - При пустых `customDomains`, `selectedPackages` или доменах Smart DNS НЕ добавлять правила с пустыми массивами `[]`.
   - Серверы Smart DNS (`smart-dns-<id>`, тип `tls` или `https`) используют `"domain_resolver": "dns-local"` **без** поля `detour` (в `sing-box 1.14.13` транспорт без `detour` уже идёт напрямую, а `"detour": "direct"` на пустой `direct` outbound падает в рантайме с `detour to an empty direct outbound makes no sense`). Их `dns.rules` ставятся до `dns-remote`, а `route.rules` (`outbound: "direct"`) — до правил `warp`.
   - Запрещено хардкодить реальные адреса сторонних Smart DNS-серверов в Kotlin-коде. Разрешён редактируемый внешний HTTPS-каталог `catalog/smart-dns.json` (в репозитории по умолчанию `"entries": []`) с ручным обновлением, валидацией каждой записи, кэшем в DataStore и добавлением записей только с `enabled = false`.
   - Разрешена ручная проверка и скачивание обновлений самого `Snapper` из GitHub Releases (`REQUEST_INSTALL_PACKAGES`, `FileProvider` строго на `cacheDir/updates/`, проверка редиректов `https://`, проверка SHA-256 и системный установщик без тихой установки). Примечание: обновление поверх установленной сборки требует одинакового signing key.
   - Не возвращать `VLESS` и внешний `SOCKS5`.
2. `VpnService.Builder` и разрешения:
   - ЗАПРЕЩЕНО смешивать `addAllowedApplication()` и `addDisallowedApplication()` в одном билдере.
   - По умолчанию исключать собственный пакет через `addDisallowedApplication(context.packageName)` (так запросы `usque` и локального `TraceChecker` не зацикливаются). Оставить хук/TODO под `VpnService.protect(fd)` для режима Lockdown.
   - НЕ добавлять `QUERY_ALL_PACKAGES`: использовать `<queries>` с `ACTION_MAIN` + `CATEGORY_LAUNCHER` и фильтровать по `Manifest.permission.INTERNET`.
   - Сверить актуальный `foregroundServiceType` и соответствующие разрешения в манифесте под `targetSdk` проекта; учесть `POST_NOTIFICATIONS` для Android 13+ (API 33+).
3. Реальные API — НЕ выдумывать:
   - Перед реализацией классов поверх `libbox.aar` сначала изучить реальные сигнатуры в `app/libs/libbox.aar` (извлечь `classes.jar` / прогнать `javap`). Если `.aar` отсутствует — оставить чистый интерфейс + заглушку с явным TODO.
   - Перед запуском `usque` проверить фактические флаги подключённого бинарника/библиотеки (`--help` или README).
4. Дисциплина правок и проверок:
   - Менять только файлы, относящиеся к текущему шагу.
   - Не вставлять в код и конфиги личные ключи, токены или реальные профили прокси.
   - Команды сборки: `.\gradlew.bat test assembleDebug` (Windows PowerShell) или `./gradlew test assembleDebug` (Bash).
   - При правке `ConfigBuilder` прогонять `sing-box check -c <file>`, если бинарник `sing-box` доступен в окружении.
   - Если коммитишь изменения в Git — без трейлеров `Co-Authored-By`.

## Эталонный JSON-конфиг `sing-box 1.14.13`
```json
{
  "dns": {
    "servers": [
      { "type": "local", "tag": "dns-local" },
      { "type": "https", "tag": "dns-remote", "server": "1.1.1.1", "detour": "warp" }
    ],
    "rules": [
      {
        "domain_suffix": ["youtube.com", "googlevideo.com", "ytimg.com", "ggpht.com"],
        "server": "dns-remote"
      }
    ],
    "final": "dns-local",
    "reverse_mapping": true
  },
  "inbounds": [
    {
      "type": "tun",
      "tag": "tun-in",
      "address": ["172.19.0.1/30"],
      "auto_route": true,
      "mtu": 1408,
      "stack": "gvisor"
    }
  ],
  "outbounds": [
    { "type": "direct", "tag": "direct" },
    {
      "type": "socks",
      "tag": "warp",
      "server": "127.0.0.1",
      "server_port": 1080
    }
  ],
  "route": {
    "rules": [
      { "action": "sniff" },
      { "protocol": "dns", "action": "hijack-dns" },
      {
        "package_name": ["com.supercell.brawlstars", "com.google.android.youtube"],
        "action": "route",
        "outbound": "warp"
      },
      {
        "domain_suffix": ["youtube.com", "googlevideo.com", "ytimg.com", "ggpht.com"],
        "action": "route",
        "outbound": "warp"
      }
    ],
    "final": "direct",
    "default_domain_resolver": "dns-local"
  }
}
```