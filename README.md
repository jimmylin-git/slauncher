# SLauncher

Android 13 車機 Launcher，介面針對 1920×720 橫向螢幕設計。左右兩側可各自選擇已安裝 App，版面比例為 3:2，並記住上次選擇。

## 建置

使用 Android Studio 開啟專案，或執行：

```powershell
.\gradlew.bat :app:assembleDebug
```

APK 位置：

```text
app\build\outputs\apk\debug\app-debug.apk
```

建立可安裝的 Release APK：

```powershell
.\gradlew.bat :app:assembleRelease
```

Release APK 位置：

```text
app\build\outputs\apk\release\app-release.apk
```

目前 Release build 為了方便原型安裝而使用 Android debug signing key；正式對外發布前應建立受保護的專用 release keystore，並在 CI/本機安全地設定簽章憑證。

## 在車機上使用

1. 安裝 `app-debug.apk`。
2. 按 Home，選擇 SLauncher 作為預設 Launcher。
3. 點左側與右側卡片，分別選擇 App。
4. 按「以 3:2 啟動」。

## 車機系統需求

SLauncher 使用公開 Android `ActivityOptions.setLaunchBounds()` API，將左右 App task 要求為 60% / 40% freeform 視窗。車機 ROM 必須宣告 `FEATURE_FREEFORM_WINDOW_MANAGEMENT`；不支援時 Launcher 會顯示提示，且不會退回 50/50 並排模式。

普通 APK 不能把任意第三方 App Activity 真正嵌入自己的 View 或 Compose 結構，也不能覆蓋 OEM 對多視窗大小、裝飾欄、焦點或輸入法的政策。若車機需要無視系統政策的固定 3:2 內嵌視窗，必須修改 ROM Framework，或使用 system-signing 的 OEM 版本。
