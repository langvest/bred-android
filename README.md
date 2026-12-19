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

Release-сборка всегда открывает production `https://bred.langvest.by/` и разрешает только его origin. Для публикации release APK нужен собственный keystore (не хранится в репозитории).
