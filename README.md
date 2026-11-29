# 平台生成器（Platform Mod）

適用於 **Minecraft 26.3 (Fabric)** 的純伺服器端工業風區塊平台生成模組。  
玩家客戶端**無須安裝模組**，只需載入配套材質包即可完整顯示立體方塊外觀與無接縫設定介面。

---

## 安裝方式（模組與材質包區分）

| 檔案 | 用途 | 放置位置 |
| --- | --- | --- |
| `platform-1.0.0.jar` | **模組本體**（純伺服器端） | 伺服器或單人存檔的 `mods/` 資料夾（需搭配 Fabric API） |
| `PlatformRP.zip` | **配套材質包**（外觀與介面） | 玩家端 `resourcepacks/` 資料夾，或由伺服器推播 |

> 可直接至右側 **[Releases](https://github.com/Canor0312/platform-mod/releases)** 下載編譯好的 `platform-1.0.0.jar` 與 `PlatformRP.zip`。

### 伺服器材質包推播（ServerResourcePackManager）
- **下載 URL**：`https://raw.githubusercontent.com/Canor0312/platform-mod/main/resourcepack/PlatformRP.zip`
- **SHA-1 URL**：`https://raw.githubusercontent.com/Canor0312/platform-mod/main/resourcepack/sha1.txt`
- **SHA-1**：`7186b51f4f47a1d766b6deb85c10c7bcc751c226`

---

## 主要功能

1. **四種平台樣式**（以 `16×16` 區塊為單位）：
   - **一般平台**：全區域統一主平面方塊
   - **棋盤平台**：2×2 格交錯棋盤樣式
   - **邊框平台**：外圍 1 格邊框＋內部主平面
   - **加粗邊框平台**：外圍 2 格加粗邊框＋內部主平面
2. **區塊大小與環境處理**：
   - 可選擇 **1×1 區塊（16×16）** 或 **3×3 區塊（48×48，以生成器所在區塊為中心，9 個區塊各自獨立套用樣式）**
   - 可開關 **清空平台上方 10 格方塊**
   - 可開關 **填補平台下方 5 格石頭**
3. **自訂方塊白名單**：
   - 預設主平面為 `minecraft:stone`（石頭），邊框為 `minecraft:deepslate_bricks`（深板岩磚）。
   - 允許石頭、平滑石頭、鵝卵石、砂岩、石磚系列、深板岩磚／瓦與全 16 色混凝土，可於 `config/platform/allowed_blocks.txt` 自由增減。
4. **範圍結界預覽與安全確認**：
   - 介面內可一鍵亮出橘色粒子邊界框線（30 秒），生成前會跳出最終確認警告。
5. **生成快照與一鍵復原**：
   - 每次生成前自動備份影響範圍（含箱子等容器 NBT），支援追查與一鍵還原。

---

## 取得方式與指令

- **合成表**：使用 `鐵錠 × 4`、`平滑石頭 × 4`、`紅石磚 × 1` 合成「✦ 平台生成器」。
- **管理員指令（OP）**：
  - `/platform give` — 發放平台生成器
  - `/platform reload` — 重新載入 `allowed_blocks.txt`
  - `/platform history [頁數]` / `/platform history player <玩家ID>` — 查詢生成紀錄（含 `[傳送]`、`[範圍]`、`[復原]` 按鈕）
  - `/platform near` — 查詢目前位置附近 16 格內的生成紀錄
  - `/platform preview <編號>` — 亮出指定紀錄的影響範圍 20 秒
  - `/platform restore <編號>` — 還原指定紀錄生成前的所有方塊與容器資料

---

## 自行編譯

```bash
./gradlew build
```

編譯產物位於 `build/libs/platform-1.0.0.jar`。
