<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/media/icon-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/media/icon-light.png">
  <img alt="Snapper" src="docs/media/icon-dark.png" width="104">
</picture>

# Snapper

Минималистичное Android-приложение без root для раздельной маршрутизации трафика (split tunneling) через локальный Cloudflare WARP и точечный Smart DNS.

[![Релиз](https://img.shields.io/github/v/release/SnrTease/snapper-tun?style=flat-square&color=5EEAD4&labelColor=0B0F14&label=%D0%A0%D0%B5%D0%BB%D0%B8%D0%B7)](https://github.com/SnrTease/snapper-tun/releases)
[![Android](https://img.shields.io/badge/Android-10%2B_(API_29)-5EEAD4?style=flat-square&labelColor=0B0F14)](app/build.gradle.kts)
[![Kotlin / Compose](https://img.shields.io/badge/Kotlin_2.2-Compose-5EEAD4?style=flat-square&labelColor=0B0F14)](gradle/libs.versions.toml)
<a href="LICENSE">
  <img src="https://img.shields.io/badge/License-GPL--3.0--or--later-5EEAD4?style=flat-square&labelColor=0B0F14" alt="License: GPL-3.0-or-later" />
</a>

[Скачать APK](https://github.com/SnrTease/snapper-tun/releases) · [Скриншоты](#скриншоты) · [Как пользоваться](#как-пользоваться) · [Сборка](#сборка-из-исходников)

</div>

<div align="center">
  <img src="docs/media/demo.gif" alt="Демо Snapper" width="260">
</div>

## Скриншоты

<div align="center">
  <table>
    <tr>
      <td align="center">
        <img src="docs/media/home-off.png" alt="Главный экран — отключено" width="210"><br>
        <sub>Главный (отключено)</sub>
      </td>
      <td align="center">
        <img src="docs/media/home-on.png" alt="Главный экран — подключено" width="210"><br>
        <sub>Главный (подключено)</sub>
      </td>
      <td align="center">
        <img src="docs/media/warp.png" alt="Экран WARP" width="210"><br>
        <sub>Настройки WARP</sub>
      </td>
      <td align="center">
        <img src="docs/media/smart-dns.png" alt="Экран Smart DNS" width="210"><br>
        <sub>Smart DNS и каталог</sub>
      </td>
    </tr>
  </table>
</div>

## Возможности

- **Split tunneling по приложениям и доменам** на базе `VpnService` и `sing-box 1.14.13` (`libbox.aar`, стек `gvisor`): выбранные пакеты и домены идут через WARP, остальной трафик — напрямую (`direct`).
- **Локальный Cloudflare WARP через `usque v5.0.0`** (`127.0.0.1:1080`): переключение транспорта `HTTP/3 (QUIC)` ↔ `HTTP/2 (TCP)`, настраиваемый SNI (по умолчанию `yandex.ru`, с сохранённым пиннингом `endpoint_pub_key`), регистрация или импорт `config.json` с правами `0600`.
- **Точечный Smart DNS (`DoT` / `DoH`)**: маршрутизация строго по `domain_suffix` мимо `warp` и без изменения системного «Частного DNS» Android, плюс прямая проверка доступности DNS wireformat-запросом и обновляемый вручную HTTPS-каталог `catalog/smart-dns.json` с кэшем в DataStore (без зашитых сторонних адресов в коде).
- **Инструмент «Поймать домены»**: 20-секундная запись обращений из потока логов `libbox`, дедупликация, копирование домена в один тап и добавление прямо в WARP или выбранный профиль Smart DNS.
- **Встроенная проверка связи и скорости**: пилюля на главном экране проверяет `cdn-cgi/trace` (`warp`, `loc`, `colo`) и скачивает 128 КБ через `127.0.0.1:1080`, отлавливая обрывы на ~24 КБ.
- **Светлая и тёмная темы, тайл в шторке Android (`Snapper`), проверка обновлений**: ручная проверка релизов в GitHub Releases, скачивание APK для `arm64-v8a` с ручными HTTPS-редиректами и потоковой проверкой SHA-256.

## Установка

1. Откройте [GitHub Releases](https://github.com/SnrTease/snapper-tun/releases) и скачайте APK для `arm64-v8a` (устройство с Android 10 / API 29 или выше).
2. Разрешите установку из этого источника в настройках Android и подтвердите установку.
3. Запустите **Snapper** и при первом включении выдайте разрешения на уведомления (Android 13+) и создание VPN-профиля.

> [!TIP]
> Для работы туннеля нужен собственный файл `config.json` (хранится локально в приватной папке `filesDir/usque/config.json`, права `0600`). Не публикуйте его и не удаляйте приложение при обновлении — установка новой версии поверх сохранит правила и конфиг, если релиз подписан тем же ключом. Если на текущей сети `api.cloudflareclient.com` недоступен, при регистрации через кнопку **«Создать»** временно включите сторонний VPN (не исключая `Snapper` из него) или импортируйте готовый файл через **«Импортировать config.json»**.

## Как пользоваться

1. **Подготовьте WARP:** на главном экране откройте плитку **`WARP`**. Оставьте **`HTTP/3 (QUIC, рекомендуется)`** и SNI `yandex.ru` (при необходимости смените домен и нажмите **`Сохранить`**). В блоке **`Регистрация WARP`** нажмите **`Создать`** или **`Импортировать config.json`**.
2. **Выберите приложения и домены:**
   - **`Приложения`** — отметьте нужные пакеты (например, YouTube).
   - **`Домены`** — добавьте домены вручную (поддерживаются полные URL и IDN) или нажмите **`+ YouTube`** в блоке **`Быстрые пресеты (WARP)`**.
3. **При необходимости настройте `Smart DNS`:** создайте профиль **`DoT (853)`** или **`DoH (HTTPS)`** (либо обновите **`Каталог Smart DNS`** кнопкой **`Обновить`**), добавьте нужные домены (можно через **`Выбрать из списка (N)`**) и нажмите **`Проверить`** (`жив · XX мс (NOERROR)`). Записи из каталога всегда добавляются выключенными.
4. **Включите туннель:** нажмите круглую кнопку питания на главном экране. После появления статуса **`Подключено`** нажмите пилюлю **`Проверить связь`** (по тапу на результат откроется подробный лист со скоростью загрузки 128 КБ и кнопкой **`Проверить снова`**).
5. **Если не хватает CDN-домена:** откройте **`Поймать домены`** (или **`Захват`** на карточке профиля Smart DNS), выберите цель (**`в WARP`** или профиль), нажмите **`Старт`**, на 20 секунд откройте нужное приложение и добавляйте домены кнопкой **`+`**. После изменения списков при активном туннеле нажмите нижнюю кнопку **`Применить изменения`**.

Для быстрого включения/выключения можно добавить тайл **`Snapper`** в шторку быстрых настроек Android.

## Как это устроено

```mermaid
flowchart TD
    A["Приложения устройства"] --> T["TUN tun0 (172.19.0.1/30, MTU 1408, gvisor)"]
    T --> S["sniff + hijack-dns"]
    S --> D{"DNS-запрос?"}
    D -- "domain_suffix Smart DNS" --> SD["smart-dns-ID (DoT/DoH, напрямую)"]
    D -- "domain_suffix WARP" --> DR["dns-remote (1.1.1.1, detour: warp)"]
    D -- "остальное" --> DL["dns-local"]
    S --> R{"Маршрутизация"}
    R -- "domain_suffix Smart DNS" --> DIR["direct"]
    R -- "package_name / domain_suffix WARP" --> W["warp (SOCKS5 127.0.0.1:1080)"]
    W --> U["libusque.so (MASQUE, -s yandex.ru)"]
    R -- "остальное" --> DIR
    APP["Процесс Snapper (usque, TraceChecker, SmartDnsChecker, каталог, updater)"] -. "addDisallowedApplication" .-> DIR
```

- **Стек:** Kotlin `2.2.20`, AGP `8.13.1`, Jetpack Compose (`BOM 2025.05.00`), Material 3, DataStore Preferences `1.1.7`, `kotlinx.serialization-json 1.9.0`, `kotlinx-coroutines 1.8.1`, JUnit `4.13.2`.
- **Нативные модули (`arm64-v8a`, `targetSdk 36`, `minSdk 29`):** `sing-box 1.14.13` (`app/libs/libbox.aar`) и `usque v5.0.0` (`app/src/main/jniLibs/arm64-v8a/libusque.so`, `useLegacyPackaging = true`).

<details>
<summary><strong>Сборка из исходников</strong></summary>

### Требования
- **JDK 17+** (проект компилируется с `JavaVersion.VERSION_17` и `jvmTarget = 17`; подойдёт JBR из Android Studio).
- **Android SDK** (`compileSdk 36`, `build-tools` для `zipalign -c -P 16`).
- **Нативные зависимости (не хранятся в Git — см. `.gitignore`):**
  - `app/libs/libbox.aar` — собранный под `android/arm64` из официального тега `sing-box v1.14.13` (Go / `gomobile` / Android NDK).
  - `app/src/main/jniLibs/arm64-v8a/libusque.so` — бинарник `usque v5.0.0` для `android/arm64` с выравниванием ELF-сегментов 16 КБ.

### Команды

Windows (PowerShell):
```powershell
.\gradlew.bat test assembleDebug --no-daemon
```

Linux / macOS:
```bash
./gradlew test assembleDebug --no-daemon
```

Собранный APK появится по пути:
`app/build/outputs/apk/debug/app-debug.apk`

В `app/build.gradle.kts` `signingConfig` для `release` сейчас не задан (`isMinifyEnabled = false`), поэтому для публикации обновлений на GitHub Releases подпись нужно настроить локально (не коммитьте `*.keystore` / `*.jks`).

</details>

<details>
<summary><strong>Частые вопросы</strong></summary>

**Зачем менять SNI в `WARP` на `yandex.ru`?**
В некоторых сетях провайдер обрывает соединение или передачу данных к Cloudflare при стандартном SNI (и при `-s cloudflare.com`). Передача `-s yandex.ru` с сохранённым пиннингом `endpoint_pub_key` помогает обойти эту фильтрацию. Если в вашей сети работает другой домен, его можно указать в `WARP → Домен SNI`.

**Почему Brawl Stars не работает через `WARP`?**
Бесплатный выход Cloudflare WARP часто сохраняет `loc=RU` (даже при `colo=FRA`), поэтому региональные ограничения на стороне Supercell не снимаются. Для таких сервисов используйте точечный `Smart DNS` (сторонний DoT/DoH-сервер с нужными доменами) и не держите игру отмеченной в `Приложения`, чтобы сырой игровой UDP-трафик не шёл двойным туннелем через `WARP`.

**Видит ли сторонний Smart DNS весь трафик телефона?**
Нет. В `Snapper` системный «Частный DNS» не меняется — на сервер Smart DNS отправляются только DNS-запросы для доменов, добавленных в конкретный профиль. Остальные запросы обслуживаются локальным резолвером (`dns-local`) или `dns-remote` (для доменов WARP).

**Почему при нажатии «Проверить» в `О приложении и обновления` пишет «Релизов на GitHub пока нет»?**
Проверка обращается к `api.github.com/repos/SnrTease/snapper-tun/releases/latest`. Пока в репозитории не опубликован ни один стабильный релиз (не `draft` и не `prerelease`), GitHub возвращает `404`.

**Можно ли запускать `Snapper` без ноутбука?**
Да. В `libusque.so` встроена регистрация (`WARP → Создать`). Если провайдер блокирует `api.cloudflareclient.com`, на время создания `config.json` включите другой VPN на телефоне, убедившись, что `Snapper` не добавлен в его исключения.

</details>

> [!NOTE]
> `Snapper` не поставляет встроенные прокси- или Smart DNS-серверы и не хранит пользовательские ключи в репозитории. Сторонние серверы, которые вы добавляете вручную или из внешнего каталога, не принадлежат проекту и видят домены отправленных к ним запросов. Используйте приложение в соответствии с законами вашей страны.

## Лицензия

Copyright (C) 2026–2027 SnrTease

Проект распространяется на условиях [GNU GPL v3.0 or later](LICENSE) (SPDX: `GPL-3.0-or-later`): вы можете распространять и/или изменять его согласно GNU General Public License версии 3 или (по вашему выбору) любой более поздней версии, опубликованной Free Software Foundation.

Внешние нативные компоненты, используемые при сборке APK (не хранятся в Git): `sing-box` (`libbox.aar`) — `GPL-3.0-or-later`, `usque` (`libusque.so`) — `MIT`.
