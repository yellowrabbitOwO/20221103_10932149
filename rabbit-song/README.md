# 兔之歌

ROG Phone 9 用的 Android 本機音樂播放器（Android 10 以上），Kotlin + Jetpack Compose + Media3。

## 建置

需要 JDK 17 以上與 Android SDK 36。用 Android Studio 開啟這個資料夾，或執行：

```
./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest
```

`app/debug.keystore` 是公開密碼的側載用簽章，讓新版可以直接覆蓋安裝；若要上架請改用私有金鑰。

## 程式結構

| 檔案 | 內容 |
| --- | --- |
| `RabbitPlayer.kt`、`ShuffleQueue.kt` | 順序、隨機、重複規則 |
| `PlaybackService.kt` | 背景播放、通知欄播放器、每首歌音量 |
| `Library.kt` | 掃描音樂資料夾與子資料夾 |
| `Lyrics.kt` | LRC、SRT、純文字解析與多語言對齊 |
| `Spectrum.kt` | 音樂視覺化的頻譜分析 |
| `Store.kt`、`Model.kt` | 設定、群組等資料（單一 JSON 檔） |
| `ui/` | 畫面 |

## 通知欄的限制

Android 的系統媒體控制最多五個按鈕，而且只有它能提供可拖曳的進度條與播放裝置名稱。
上一首、播放、下一首與叉叉占四格，所以順序與重複合併成一個按鈕，依序切換六種模式：
順序單次、順序循環、隨機單次、隨機循環、單首重複、單首停止。
每輪是否重新排序則在 App 內設定。

## 更換圖片

| 用途 | 檔案（`app/src/main/res/`） | 尺寸 |
| --- | --- | --- |
| App 圖示前景 | `drawable/ic_launcher_foreground` | 1024×1024 PNG 透明背景，主體放在中央直徑 620 的圓內 |
| App 圖示背景 | `values/themes.xml` 的 `rabbit_yellow`，或同尺寸不透明圖片 | 1024×1024 |
| 預設歌曲圖片 | `drawable-nodpi/default_cover.png` | 1080×1080 |
| App 內 LOGO | `drawable/logo_dark` | 512×512 PNG 透明背景 |
| 通知欄小圖示 | `drawable/ic_notification` | 96×96 PNG，純白加透明背景 |

以 PNG 取代 `drawable/` 裡的向量圖時，請放進 `drawable-nodpi/` 並刪除同名的 `.xml`。
