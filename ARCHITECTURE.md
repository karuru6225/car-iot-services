# システム全体構成

```text
┌──────────────────────────────────────────────────────────────┐
│  デバイス層                                                    │
│  esp32_iot_gateway/   (ESP32-S3-MINI-1 + SIM7080G)           │
│    OTA チェック（AWS IoT Jobs）→ MQTT over TLS → AWS IoT Core │
│  m5atom_iot_gateway/  (M5Atom S3 — 段階的廃止予定)           │
│    電圧測定・BLE スキャン → MQTT over TLS → AWS IoT Core      │
├──────────────────────────────────────────────────────────────┤
│  モバイル層                                                    │
│  car_iot_android/     (Kotlin + Jetpack Compose)             │
│    esp32_iot_gateway と BLE 接続 → 計測値・OBD-II を受信      │
│    Foreground Service で常時接続、Room に蓄積                 │
│    → API GW へバッチアップロード（Cognito 認証、LTE 経路とは別）│
├──────────────────────────────────────────────────────────────┤
│  クラウド層 (infra/)                                           │
│  IoT Core → Topic Rule → Lambda(ingest) → S3(data)           │
│  IoT Jobs → OTA 更新ジョブ管理 → デバイス → S3(firmware) DL  │
│  API GW → Lambda(query/delete) → Athena → S3                 │
│  CloudFront → S3(web) → Web 管理画面                          │
├──────────────────────────────────────────────────────────────┤
│  外部連携（mnemosyne 向け 読み取り専用 MCP サーバ）            │
│  API GW(/mcp) → Lambda(car_mcp) → Athena・S3・Shadow           │
│    Cognito M2M トークン＋専用 JWT Authorizer で認証           │
└──────────────────────────────────────────────────────────────┘
```

## クラウドインフラ（infra/）

Terraform で管理。主要リソース：

| リソース | 役割 |
| --- | --- |
| AWS IoT Core Thing + Policy | デバイス認証・MQTT エンドポイント（Thing はプロビジョニングスクリプトで作成、証明書は Terraform 管理外） |
| IoT Thing Group `ota-target-car-iot-gw-v1` / `-v2` | 基板バージョン別のOTA配信対象デバイス管理（`provision_device.ps1`が自動登録） |
| IoT Topic Rule | MQTT メッセージを Lambda ingest に転送 |
| AWS IoT Jobs | OTA・コマンド（ah_reset 等）のジョブキュー管理・状態追跡（QUEUED→IN_PROGRESS→SUCCEEDED/FAILED） |
| Lambda `ingest` | JSON を S3 に保存（パーティション付き）。`data_bin`（MsgPack）はmagicバイト・CRC32でパケット破損を検知し、不一致時は`corrupted`バケットへ退避 |
| S3 バケット（データ用） | `raw/year=/month=/day=/hour=/` 階層構造（非公開） |
| S3 バケット（破損データ退避用） | CRC32不一致の生バイナリを保存（非公開、30日で自動削除。診断用） |
| S3 バケット（ファームウェア配布用） | OTA firmware.bin 配置（証明書をファームに含まないため公開可） |
| Glue Database + Table | S3 データのスキーマ定義・パーティションプロジェクション |
| Athena Workgroup | SQL クエリ実行 |
| Lambda `query` | Athena 非同期クエリ発行・結果取得 |
| Lambda `delete` | `s3_keys` 直接削除 or Athena で対象特定 → S3 オブジェクト削除 |
| Cognito User Pool + App Client | ユーザー認証・JWT 発行（Hosted UI） |
| API Gateway JWT Authorizer | Cognito JWT トークン検証 |
| API Gateway HTTP API | `GET /data`, `DELETE /data` |
| S3 バケット（Web 用） + CloudFront + Route53 | カスタムドメインで管理画面ホスティング |
| ACM 証明書（us-east-1） | CloudFront 用 TLS 証明書 |
| Lambda `car_mcp` + Cognito M2M クライアント | mnemosyne（個人用AIアシスタント）向けの読み取り専用 MCP サーバ（`ANY /mcp`、専用 JWT Authorizer）。詳細は `HANDOFF_mnemosyne.md` 8章 |
| Lambda `car_dashboard` + Cognito M2M クライアント | 電子ペーパー端末のダッシュボード向けに、24時間分の電圧・積算電荷量・充電リレーの履歴を返す読み取り専用 API（`GET /dashboard/battery`、専用 JWT Authorizer）。コードは `car_mcp` と共用（`car_mcp/dashboard.py`） |
| Lambda `dashboard_share` | 家のサーバーがまとめたダッシュボードの文（外気温と電池の24時間分）を S3 `dashboard/latest.txt` に1つだけ預かり、家の外の端末に渡す（`PUT`/`GET /dashboard/latest`）。PUT は `car_dashboard` のクライアントのスコープ `car-dashboard/write`、GET は家のサーバーが端末に渡した合言葉で、AWS にはその SHA-256 だけを置く |

## Web 管理画面（web/index.html）

- **単一ファイル**の静的 SPA（CloudFront + S3 で配信、`aws_s3_object` で Terraform 管理）
- Chart.js 4 で電圧・温度・湿度・CO2 を独立したグラフで表示（アコーディオン切り替え）
- グラフ間でホバー縦線を同期（カスタム Chart.js プラグイン + AbortController）
- API エンドポイント・Cognito 設定は Terraform デプロイ時に HTML へ直接埋め込み（プレースホルダー置換）
- ラベル設定（addr/id の表示名）は S3 に保存（`GET/PUT /labels`）
- 認証トークン（id_token）は `sessionStorage` に保存、未ログイン時は Cognito Hosted UI にリダイレクト

## デバイス側アーキテクチャ

各デバイスの詳細は個別の ARCHITECTURE.md を参照：

- `esp32_iot_gateway/ARCHITECTURE.md` — 3 層構成（device / domain / service）・依存ルール・命名規則
- `m5atom_iot_gateway/ARCHITECTURE.md` — 4 層構成（domain / infra / app / presentation）・依存ルール・include 順序規則
