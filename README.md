# Hyper Battery Monitor

Локальный мониторинг расхода батареи для Xiaomi/Poco (HyperOS, Android 14–17).
Без рекламы, без трекинга, без AndroidX/Room — только системные View, сырой SQLite и
Shizuku API для расширенного уровня. Сеть используется **только** при ручной проверке
обновлений на GitHub Releases (кнопка в «Настройках»); фоновых проверок и телеметрии нет.

## Установка и права

APK из GitHub Releases: `HyperBatteryMonitor-vX.Y.Z.apk` (страница
`https://github.com/NetlApps/HyperBatteryMonitor/releases/latest`).

```powershell
$adb = "C:\Users\NeTLA\platform-tools\adb.exe"

& $adb install -r HyperBatteryMonitor-v1.0.1.apk

# расширенный уровень (dumpsys batterystats / dumpsys power) без root:
& $adb shell pm grant com.batterymonitor.hyper android.permission.DUMP

# SoT по системным событиям и фоновые приложения:
& $adb shell appops set com.batterymonitor.hyper GET_USAGE_STATS allow
& $adb shell pm grant com.batterymonitor.hyper android.permission.PACKAGE_USAGE_STATS

# тип сети 5G/4G и уровень сигнала:
& $adb shell pm grant com.batterymonitor.hyper android.permission.READ_PHONE_STATE

# тихое уведомление:
& $adb shell pm grant com.batterymonitor.hyper android.permission.POST_NOTIFICATIONS

# отключить оптимизацию батареи (или кнопкой в приложении):
& $adb shell dumpsys deviceidle whitelist +com.batterymonitor.hyper
```

Альтернатива ADB для расширенного уровня — Shizuku: установить Shizuku, запустить его
через ADB/root, открыть Battery Monitor → «Настройки» → «Запросить» в строке dumpsys.

## OTA-обновления с GitHub

- Вкладка **«Настройки»**, первый пункт — **«Проверка обновлений»**.
- Проверка выполняется **только вручную** по нажатию кнопки. Ни сервис, ни приложение
  при запуске не обращаются к сети; `INTERNET` нужен исключительно для запроса к
  `api.github.com` / скачивания APK в момент нажатия.
- Приложение запрашивает `releases/latest`, сравнивает версию с установленной
  (`versionName`), при наличии новой версии показывает список изменений и предлагает
  «Скачать и установить».
- Перед установкой APK проверяется: размер, SHA-256 из ассета `.sha256`, имя пакета,
  совпадение `versionName` с релизом и **цифровая подпись** (сертификат должен совпадать
  с установленным приложением). Затем файл отдаётся системному установщику через
  минимальный `ContentProvider` (`UpdateFileProvider`, без AndroidX FileProvider).
- Android один раз попросит разрешить «Установку неизвестных приложений» для Battery
  Monitor — после возврата в приложение установка продолжится автоматически.

### Как выпустить новую версию

1. Поднять `versionCode` (+1) и `versionName` (например, `1.0.2`) в `app/build.gradle.kts`.
2. Закоммитить и поставить тег, совпадающий с `versionName`:
   ```powershell
   git commit -am "Release v1.0.2"
   git tag v1.0.2
   git push origin main --tags
   ```
3. GitHub Actions (`.github/workflows/release.yml`) проверит соответствие тега и
   `versionName`, прогонит тесты, соберёт `assembleRelease` и опубликует GitHub Release
   с файлами `HyperBatteryMonitor-v1.0.2.apk` и `HyperBatteryMonitor-v1.0.2.apk.sha256`.
4. В приложении: «Настройки» → «Проверить обновление».

### Подпись

`keystore/hbm-release.jks` (alias `hbm`, пароль по умолчанию `hbm-release-2026`,
переопределяется переменными окружения `HBM_STORE_PASSWORD`, `HBM_KEY_ALIAS`,
`HBM_KEY_PASSWORD`) используется и для локальных debug-сборок, и для release-сборок в CI.
Благодаря этому APK из GitHub Releases ставится поверх уже установленного приложения
без удаления данных (одинаковый сертификат
`3c87cd45660372078efb214d8ef18a681d85b37789ba1fe4a376296c40b98322`).
Ключ лежит в репозитории, так как это self-distributed приложение без публикации в
Google Play; для смены ключа замените файл и переменные окружения.

## Сборка

```powershell
$env:JAVA_HOME = "C:\Users\NeTLA\android-tools\jdk\jdk-17.0.20.1+1"
$env:ANDROID_HOME = "C:\Users\NeTLA\android-tools\sdk"
Set-Location C:\Users\NeTLA\BatteryMonitor
.\gradlew.bat assembleDebug        # app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat assembleRelease      # app\build\outputs\apk\release\app-release.apk
.\gradlew.bat testDebugUnitTest    # JUnit-тесты парсеров и OTA-логики
```

## Структура

- `collect/BatteryReader.kt` — базовый уровень: `BatteryManager`, sysfs, `ConnectivityManager`, `TelephonyManager`.
- `collect/UsageCollector.kt` — SoT и фоновая статистика через `UsageStatsManager`.
- `collect/BatteryStatsParser.kt` — парсер `dumpsys batterystats` и `dumpsys power`.
- `collect/DumpExecutor.kt`, `collect/ShizukuShell.kt`, `shizuku/ShellUserService.kt` — dumpsys через DUMP или Shizuku UserService (AIDL).
- `collect/Collector.kt` — срезы, дельты накопленных счётчиков, сессия «с зарядки», аномалии, fallback по UsageStats.
- `data/Db.kt` — SQLite (`snapshots`, `consumers`, `anomalies`), хранение 14 дней срезов и 30 дней аномалий.
- `service/MonitorService.kt` — Foreground Service (specialUse), тихое уведомление, срезы каждые 10 минут.
- `export/Exporter.kt` — экспорт сессии в CSV/TXT в `Download/HyperBatteryMonitor/` через MediaStore + share intent.
- `update/UpdateChecker.kt` — разбор GitHub Releases и сравнение версий (только по кнопке).
- `update/Updater.kt` — загрузка APK, проверка SHA-256/подписи и запуск системного установщика.
- `update/UpdateFileProvider.kt` — минимальный ContentProvider для выдачи APK установщику.
- `ui/*` — тёмный дашборд, вкладки «Потребители», «Аномалии», «Настройки» (обновления + разрешения).
