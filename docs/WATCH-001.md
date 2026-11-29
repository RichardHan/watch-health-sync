# WATCH-001｜Galaxy Watch 自動健康摘要

## 目標
Android APK 在同一支手機接收兩支新舊 Galaxy Watch 輪戴時同步的資料，不要求每日開 App 或手動匯出。第一版區分上班分時與睡眠；只在本人選定的私人 Google Sheet 寫入摘要。AI 讀取另行授權。

## PR 切分
1. **本 PR：規格與合成資料驗收**。無 APK、無外部寫入、無真實資料。
2. **PR 2：本機 APK 與 Health Connect 唯讀**。接步數、心率及睡眠，先顯示預覽；確認兩支錶的型號、背景讀取和來源欄位。以 fake connector 跑回歸。
3. **PR 3：私人 Sheet 自動同步**。限本人挑選的檔案，使用最小權限；以合成資料測過離線、重啟及撤銷才開放真實資料出口。

## 資料與同步
- 路徑：Galaxy Watch → Samsung Health（手機）→ Health Connect → 本機摘要 → 使用者選定的 Google Sheet。
- **上班分時**：使用者自訂工作時段，不讀位置或公司日曆。30 分鐘區間記起訖、心率中位數與樣本數、步數、來源可辨識狀態、更新時間；同一個桶只選單一可驗證的心率來源，不混算兩支錶。
- **睡眠／每日**：跨午夜依起床日入列，記入睡、起床、睡眠長度；睡眠分期、夜間心率與 HRV 僅在來源有可驗證資料時填。HRV 不當壓力分數；沒有資料留空，不填 0。
- 以台灣時區切分；睡眠依日期更新，上班依日期＋時間桶更新。補算最近三天的晚到資料。同一段睡眠不重複累加；步數用 Health Connect 合計並驗證輪戴的重疊處理。只有裝置資訊實際能辨認才標新／舊錶，否則標未知；不猜測錶來源。
- 初次才選表、授權資料類型及背景讀取；選用 Google 的單檔授權（drive.file）。重試前讀回、不覆蓋手填欄；撤銷授權停寫，需本人重新連接。背景排程允許延遲，不承諾即時。Android 強制停止應與一般關閉 App 分開驗收，不承諾強制停止後可自行恢復。
- 禁止將原始健康紀錄、裝置序號、認證資料、Sheet ID 或 OAuth 憑證提交到 Git；不要把原始健康資料寫入日誌。

## 合成資料驗收
| 情境 | 通過條件 |
|---|---|
| 白天來源 A、晚上來源 B | 工作桶與睡眠列各自正確；缺裝置資料不推定來源 |
| 夜間跨午夜、兩來源重疊 | 歸入起床日；同一段睡眠只計一次 |
| 晚到連續心率、斷網或重啟 | 補到原工作時段；重跑不增列 |
| 未授權或授權撤銷 | 停止讀取／對外同步；不擴大權限 |
| HRV 缺值、沒有心率樣本 | 健康指標留空；不輸出壓力分數 |
| API 回應逾時但已寫入 | 讀回確認，不盲目新增 |
| 一般關閉、背景限制和強制停止 | 分開記結果；不把任何情況視為已驗證 |

## 尚待確認
兩支錶的實際型號、是否都能將資料同步到同一手機、Health Connect 的來源辨識、連續心率延遲與 HRV 可讀性。第一個驗收從合成資料開始，不需要提供任何健康截圖或實值。

## 參考
- [Samsung Health 與 Health Connect](https://developer.samsung.com/health/health-connect-faq.html)
- [Android 聚合與背景讀取](https://developer.android.com/health-and-fitness/health-connect/aggregate-data)
- [Health Connect 裝置欄位](https://developer.android.com/reference/kotlin/androidx/health/connect/client/records/metadata/Metadata)
- [Google Picker](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker#use_the_google_picker_with_android_apps)
