# EVK GNSS Receiver

EVK GNSS Receiver 是一個 Android App，可使用 u-blox EVK-X20P 或手機內建 GPS 定位，並透過 MQTT 將定位與行動網路訊號送到 PC 記錄。使用 EVK 時，App 也能接收 PointPerfect 修正資料並顯示 RTK 狀態、速度與行進方向。

## App 實際畫面

以下是 Debug 版 App 在 Android 模擬器上的實際截圖。MQTT 位址與手機 GPS 座標為測試資料。

| EVK 模式 | 本機記錄與補傳 | 手機 GPS 模式 |
| --- | --- | --- |
| <img src="docs/screenshots/evk-home.png" alt="EVK 模式首頁，顯示定位來源切換、EVK USB 與 MQTT 連線" width="240"> | <img src="docs/screenshots/evk-local-recording.png" alt="本機記錄面板，包含只存手機、一起收錄手機 GPS、開始記錄和補傳 MQTT" width="240"> | <img src="docs/screenshots/phone-gps.png" alt="手機 GPS 模式首頁，顯示定位成功、經緯度與水平精度" width="240"> |

## 建置與安裝

- **開發環境**需要 Android Studio 和 Android SDK API 37。專案內附 Gradle Wrapper。
- **實機**需要搭載 Android 8.0（API 26）以上的手機。EVK 定位需要支援 USB Host／OTG 的手機、EVK-X20P、GNSS 天線及可傳輸資料的 USB 線。手機 GPS 定位需要手機內建衛星定位功能。
- **RTK 修正**需準備 PointPerfect 的 NTRIP 憑證。若要在 **PC 記錄**，需準備 MQTT broker 和 Python。

用 Android Studio 開啟專案並同步 Gradle，即可執行 `app`。在 Windows PowerShell 的專案根目錄執行下列指令，可建置 Debug APK 並執行單元測試。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

建置完成後，APK 位於 `app/build/outputs/apk/debug/app-debug.apk`。

## 連接 EVK

1. 接好 EVK 的 GNSS 天線，將 EVK 接到手機的 USB／OTG 連接埠。
2. 在首頁選擇 **EVK**，按 **連接 EVK** 並允許 App 存取 USB 裝置。EVK 須透過 USB 輸出 `UBX-NAV-PVT` 訊息。
3. 查看首頁的定位狀態、衛星數、水平精度與修正資料年齡。展開 **即時速度與方位（GNSS + IMU）** 可查看速度、行進方向與羅盤。

**更新率**可選 1、2、5 或 10 Hz，預設 10 Hz。App 會顯示 EVK 的回覆和依 NAV-PVT 訊息計算的實測頻率。更新率指令只寫入 EVK 的 RAM，App 每次連接 EVK 時會套用已儲存的設定。

如已量到 USB 固定延遲，可在 **延遲補償** 輸入 0–1000 ms，於下次連接 EVK 時生效。不確定時可保留預設 0 ms。

## 使用手機 GPS

在首頁的 **定位來源** 選擇 **手機 GPS**，開啟手機定位並允許 App 存取**精確位置**。取得衛星定位後，首頁會顯示經緯度和估計水平精度。App 在前景收集手機座標，MQTT 已連線時會把座標、精度及最近的行動網路訊號送到 PC。切換到手機 GPS 會中斷 EVK 和 NTRIP。

## 啟用 PointPerfect NTRIP 修正

1. 在 Thingstream 找到對應裝置的 **Credentials**，將 NTRIP 主機、連接埠、帳號與密碼填入 App 的 **NTRIP 設定**。App 預設使用 TLS、連接埠 `2102` 和掛載點 `NEAR-SPARTN`，請依憑證內容調整。
2. 可按 **測試帳密並列出掛載點** 檢查設定。儲存後，先接上 EVK，再按 **NTRIP 連線**。
3. App 會等待 EVK 有定位資料，定期向 NTRIP 伺服器送出 GGA，並透過 USB 將收到的 SPARTN 修正資料轉送給 EVK。首頁會顯示修正連線狀態與 RTK FLOAT／FIXED 等定位狀態。

使用完畢可按 **NTRIP 中斷** 關閉修正連線。App 的使用時間是本機紀錄，正式額度與用量以 Thingstream 裝置的 **Activity** 頁面為準。

## 透過 MQTT 在 PC 記錄

1. 準備一個手機與 PC 都能連線的 MQTT broker。
2. 在 App 的 **MQTT 設定** 填入 broker 主機、連接埠、帳號與密碼。儲存後回首頁按 **連線**。若 broker 跑在 PC 上，手機端請填 PC 在區域網路上的 IP。
3. 在 PC 的專案根目錄啟動記錄工具，依提示輸入同一個 broker 的連線資料。若 broker 就在這台 PC 上，記錄工具可使用 `127.0.0.1`。

```powershell
python -m pip install "paho-mqtt>=2"
python tools/mqtt_gnss_logger.py
```

兩種來源都發布至 `gnss/evk01/position`。定位記錄含 `latitude_deg`、`longitude_deg`、`horizontal_accuracy_m` 和 `cellular`。手機 GPS 的 `source` 是 `ANDROID_GNSS`，其水平精度是 Android 估計的 68% 信賴半徑（公尺），未提供時為 `null`。EVK 的 `source` 是 `UBX-NAV-PVT`，也包含 `imu`、`fusion` 和 `ntrip`。執行記錄工具時，可選擇是否略過無效定位。

| 輸出檔 | 內容 |
| --- | --- |
| `tools/gnss_data/gnss_positions.jsonl` | 逐筆附加保留的訊息，每行一筆 JSON。 |
| `tools/gnss_data/latest_position.json` | 最近一筆保留的定位訊息。 |

### 本機記錄與手動補傳

1. 在首頁打開 **只存手機**，設定 **一起收錄手機 GPS**，再按 **開始記錄**。記錄在 App 前景執行，資料存在手機的 App 專用資料庫。
2. **EVK 模式**會儲存 EVK 的原始定位時間、經緯度、精度、RTK 狀態、修正資料年齡、NTRIP 狀態與最近的 4G／5G 讀值。打開手機 GPS 開關時，同一筆資料的 `phone_gps` 另存手機的經緯度、水平精度、定位時間及與 EVK 封包接收時間的差值 `age_ms`。App 配對 5 秒內的手機定位，等待手機定位期間 `phone_gps` 為 `null`。**手機 GPS 模式**關閉手機 GPS 收錄時，App 每 2 秒記一筆 `source: ANDROID_CELLULAR` 的訊號和量測時間。讀取行動訊號仍需精確位置權限。
3. 按 **停止記錄**。開啟新版 PC 記錄工具並確認已訂閱，然後讓 App 連上 MQTT，再按 **補傳 MQTT**。App 保留原始時間和每筆固定的 `record_id`，等 broker 確認後才更新補傳進度。連線中斷時，重新連上後再按補傳即可接續。

純訊號資料會寫入 PC 的 JSONL。新版 PC 工具以 `record_id` 避免 MQTT 重送時重複寫入，重新開啟工具後也會沿用歷史檔中的 ID。

#### 清除本機資料

1. 在首頁的 **本機記錄與補傳** 區塊停止記錄，並等目前的補傳作業結束。
2. 依需要選擇清除範圍。
   - **清除已補傳資料**只刪除手機上已收到 MQTT broker 確認的記錄，保留待補傳資料。
   - **清除全部資料**刪除手機上所有本機記錄，包含待補傳資料。清除後，這些待補傳的資料將無法再從手機送出。
3. 在確認對話框按 **清除已補傳** 或 **清除全部** 執行，也可以按 **取消** 返回。操作後，可在面板查看剩餘的待補傳與已補傳筆數。

### 行動網路訊號熱圖資料

Android 需要**精確位置**權限才能提供基地台小區資訊。App 在首頁可見、EVK 已連接或手機 GPS 已啟用時收集行動網路訊號，並附在所選來源的定位紀錄上。

每筆 GNSS JSON 的 `cellular` 陣列可同時包含 LTE 與 NR 服務小區。手機未回報的欄位為 `null`。若未授權、沒有可用小區或資料已超過 5 秒，陣列可能是 `[]`。

| 欄位 | 用途 |
| --- | --- |
| `rat`、`serving` | `LTE` 或 `NR`，以及 `primary`、`secondary` 或 `registered`。 |
| `pci`、`cell_id`、`channel_number` | 實體小區識別碼、小區 ID 和頻道編號（LTE 的 EARFCN 或 NR 的 NR-ARFCN）。 |
| LTE 指標 | `rsrp_dbm`、`rsrq_db`、`rssi_dbm`、`rssnr_db`。 |
| 5G NR 指標 | `ss_rsrp_dbm`、`ss_rsrq_db`、`ss_sinr_db`。 |
| `elapsed_realtime_ms`、`age_ms` | 數據機回報的時間（手機開機後毫秒），以及回報距離定位樣本的時間差（毫秒）。EVK 以 App 收到封包的時間對照，手機 GPS 以定位時間對照。 |

在 PC 讀取 `gnss_positions.jsonl` 時，取有有效 `latitude_deg`、`longitude_deg` 的列，再依 `rat` 選用同一個訊號指標。GNSS 更新可能比數據機快。同一次記錄中，同一小區、相同 `elapsed_realtime_ms` 的多筆資料可以保留 `age_ms` 最小的一筆，避免同一個訊號讀值被重複計入熱圖。手機型號、數據機及連線模式會影響回報欄位與頻率。

## 網路測速（UDP）

在自有 PC 或伺服器上啟動測試端點。需要 Python 3.8 以上，使用標準函式庫。

```powershell
python tools/udp_speed_test_server.py --bind 192.168.1.100 --port 5202
```

將範例 IP 換成 PC 上手機可到達的 IPv4 位址。防火牆需允許測試網路使用同一個 TCP 與 UDP 連接埠。使用私有網路或受信任的 VPN，配對碼在測試工具啟動時產生，測試協定不加密。

1. 展開 App 首頁的 **網路測速（UDP）**，輸入伺服器 IP 或主機名稱、Port 和 PC 顯示的配對碼。
2. 選擇**上傳**或**下載**、目標速率（0.1–50 Mbps）、測試時間（1–60 秒）。預設走**行動網路**，連同一個區網做測試時可選**系統預設**。Android 17 使用系統預設網路測區網時，需允許區域網路存取。
3. 按**開始測試**。結果顯示接收端實際收到的 UDP 負載速率、丟包率與抖動，至少收到兩個不重複封包才能計算抖動。可按**停止測試**，App 離開前景時也會停止。

上傳由 PC 統計接收結果，下載由手機統計。PC 端點一次處理一場，使用本專案的測試協定。用行動網路時，PC 端點必須能透過行動網路到達，家中 Wi‑Fi 的區網 IP 通常只能在同一區網使用。測試流量會占用網路頻寬和行動數據。

## 專案結構

- [`app/src/main`](app/src/main) 包含 Android 介面、USB／UBX 解析、NTRIP、MQTT 和速度融合。
- [`app/src/test`](app/src/test) 包含 JVM 單元測試。
- [`app/src/androidTest`](app/src/androidTest) 包含 Android 儀器測試。
- [`tools/mqtt_gnss_logger.py`](tools/mqtt_gnss_logger.py) 是 PC 端 MQTT 記錄工具。
- [`tools/udp_speed_test_server.py`](tools/udp_speed_test_server.py) 是 PC 端 UDP 測速工具。
