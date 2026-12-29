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
| `SpeakerGuard.kt` | 手機外放前的確認 |
| `Library.kt` | 掃描音樂資料夾與子資料夾 |
| `Lyrics.kt` | LRC、SRT、純文字解析與多語言對齊 |
| `Spectrum.kt` | 音樂視覺化的頻譜分析 |
| `Store.kt`、`Model.kt` | 設定、群組、播放列表與位置（JSON 檔） |
| `ui/` | 畫面 |

## 通知欄的限制

Android 的系統媒體控制最多五個按鈕，而且只有它能提供可拖曳的進度條與播放裝置名稱。
五格是上一首、播放、下一首、順序、重複，因此沒有叉叉：先暫停，再把播放器滑掉即可關閉。

## 更換圖片

都在 `app/src/main/res/drawable-nodpi/`，直接以同名 PNG 取代。

| 用途 | 檔案 | 尺寸 |
| --- | --- | --- |
| App 圖示前景 | `ic_launcher_foreground.png` | 1024×1024 透明背景，主體放在中央直徑 620 的圓內 |
| App 圖示（主題單色版） | `ic_launcher_mono.png` | 同上，純白 |
| 預設歌曲圖片 | `default_cover.png` | 1080×1080 |
| App 內 LOGO | `logo_dark.png` | 512×512 透明背景 |
| 通知欄小圖示 | `ic_notification.png` | 96×96 純白加透明背景 |

App 圖示背景色在 `mipmap-anydpi-v26/ic_launcher.xml`。
