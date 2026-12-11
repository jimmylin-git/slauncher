# SLauncher

Android 13 車機 Launcher，介面針對 1920×720 橫向螢幕設計。左右兩側可各自選擇一般使用者 Launcher App，初始比例為 3:2，並可拖曳中線自由調整。

左側保留 6 個 App slot：前 4 個切換左框，後 2 個切換右框。短按已選 slot 會把 App 顯示到對應框，長按清除；清除後顯示 `+`。所有控制會在左側 bar 內等間距分配。

左側 bar 底部提供垂直媒體音量控制、靜音鍵與 App Drawer。

中線可在四種比例間拖曳切換：3:2 的左大右小、左小右大，以及大框完整 16:9 的左大右小、左小右大。側欄會覆蓋在框面上，不會因顯示或隱藏改變框的尺寸。縮放會透過 `VirtualDisplay.resize()` 原地套用，不重啟框內 App。左側另有 App Drawer；App picker 會包含有 Launcher icon 的系統 App（例如 YouTube），但不顯示 Service 或 hidden Activity。

## Shizuku 3:2 模式

安裝並啟動 [Shizuku](https://shizuku.rikka.app/download/) 後，按 Launcher 上方的「連接 Shizuku」並允許權限。左右框各會建立一個 Virtual Display；選完 App 後，App 直接顯示在對應的框內，不需要再按外部雙視窗按鈕。

首次允許 Shizuku 權限後，SLauncher 會在開啟、回到前景或偵測到 Shizuku service 啟動時自動連線。

SLauncher 將 Virtual Display Surface 綁到每個框，使用 `cmd activity start-activity --display` 把 App 開到該顯示，並透過 `cmd input -d` 將框內 tap/swipe 傳回對應 Display。未連接 Shizuku 時仍可選擇原生 1:1 分屏。

這是 Virtual Display + Surface mirroring，不是真正把第三方 Activity 嵌入 Compose View。後者需要 `android.app.ActivityView`、`MANAGE_ACTIVITY_TASKS`/OEM system 簽章；Shizuku shell UID 不能把這些權限轉交給一般 Activity。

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

SLauncher 使用公開 Android `ActivityOptions.setLaunchBounds()` API，將左右 App task 要求為 60% / 40% 視窗邊界。車機 ROM 必須同時宣告且真正支援 `FEATURE_FREEFORM_WINDOW_MANAGEMENT`。普通 APK 無法呼叫 Framework 的 windowing-mode system API，也無法在 OEM 只開放 1:1 分屏時強制切成 freeform。

只支援原生 50:50 分屏的車機會改用 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 開啟兩個 App，並顯示提示。普通 APK 無法調整這類 OEM 分屏的固定 1:1 分隔線。

普通 APK 不能把任意第三方 App Activity 真正嵌入自己的 View 或 Compose 結構，也不能覆蓋 OEM 對多視窗大小、裝飾欄、焦點或輸入法的政策。若車機需要無視系統政策的固定 3:2 內嵌視窗，必須修改 ROM Framework，或使用 system-signing 的 OEM 版本。
