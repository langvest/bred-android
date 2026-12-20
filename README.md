# БРЭД для Android

Тонкая нативная WebView-оболочка для веб-приложения БРЭД (`https://bred.langvest.by/`), реализующая тот же контракт моста, что расширение и userscript из репозитория `langvest/ururu`.

Приложение не хранит пароль и не разбирает токены/профиль: оно загружает PWA, прокидывает команды `PING` / `FETCH` / `LOGIN` / `LOGIN_CANCEL` через `document_start`-shim и `WebMessageListener`, а вход выполняет в `BottomSheetDialog` с официальной страницей РИОС. Возврат в PWA — сырой `storageValue` из `localStorage`; HTTP-запросы идут через OkHttp без cookies и только на разрешённые origin'ы.

## Сборка

Требуются JDK 17+ (проверено на JDK 21) и Android SDK с `platforms;android-35`, `build-tools;35.0.0`, `platform-tools`.

```powershell
./gradlew.bat testDebugUnitTest
./gradlew.bat assembleDebug
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

Debug-сборка по умолчанию открывает staging `https://bred-dev.langvest.by/` и разрешает его origin. Для локального адреса можно переопределить URL при сборке:

```powershell
./gradlew.bat assembleDebug -PbredStartUrl=http://10.0.2.2:3000/
```

## Локальная проверка на эмуляторе

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd bred_test -no-audio -no-boot-anim -gpu auto -memory 4096
```

После запуска эмулятора собрать и установить debug APK:

```powershell
./gradlew.bat assembleDebug
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" -s emulator-5554 shell am start -n by.langvest.bred/.MainActivity
```

## Release-сборка

Для release-сборки нужен собственный keystore. Параметры подписи читаются из `keystore.properties` в корне проекта (файл не коммитится, как и сам keystore):

```properties
storeFile=D:/path/to/bred-release.jks
storePassword=...
keyAlias=bred
keyPassword=...
```

Сборка production-релиза:

```powershell
./gradlew.bat testDebugUnitTest assembleRelease
```

Release APK: `app/build/outputs/apk/release/app-release.apk`. В release включены R8 (`isMinifyEnabled`) и `isShrinkResources`; приложение открывает production `https://bred.langvest.by/` и разрешает только его origin.

Для локальной QA-проверки release-кода можно временно собрать релиз со staging-URL (в production-артефакт этот флаг не передаётся):

```powershell
./gradlew.bat assembleRelease -PbredReleaseStartUrl=https://bred-dev.langvest.by/
```
