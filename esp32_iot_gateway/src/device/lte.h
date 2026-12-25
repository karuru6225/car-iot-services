#pragma once
#include <Arduino.h>
#include <functional>
#include <time.h>

#define TINY_GSM_MODEM_SIM7080
#define TINY_GSM_RX_BUFFER 1024
#define SerialAT Serial2
#include <TinyGsmClient.h>

static const char *APN = "soracom.io";
static const char *APN_USER = "sora";
static const char *APN_PASS = "sora";
static const int SEND_INTERVAL_SEC = 60;

class Lte
{
public:
  // モデム初期化・APN 設定・GPRS 接続・時刻同期・証明書設定
  void setup();

  // ネットワーク登録 + GPRS 接続（再接続にも使用）
  bool connect();

  // GPRS + MQTT 切断 + LTE 電源オフ
  void disconnect();

  // ラジオオフ（DeepSleep 前に呼ぶ）
  void radioOff();

  // モデムの電源を物理的に入れ直し、setup() からやり直す（固着からの復旧用）。
  // 復旧後のネットワーク接続の成否を返す。MQTTの接続・購読は失われる。最大で約2分ブロックする
  bool powerCycle();

  // 電源オフ（完全に電源を切る。再度電源オンするには setup() を呼ぶ必要がある）
  void powerOff();

  // GPRS 接続中か確認
  bool isConnected();

  // AT+CSQ で電波品質を取得する（0〜31、99=不明）
  int signalQuality();

  // AT+CCLK? で ESP32 RTC を UTC に同期
  bool syncTime();

  // AT コマンド送受信（service/mqtt, service/https が使用）
  String sendCmdResp(const char *cmd, uint32_t timeoutMs = 3000);
  bool sendCmd(const char *cmd, uint32_t timeoutMs = 3000);

  bool readFile(const char *filename, std::function<bool(const uint8_t *, size_t)> onChunk);
  bool deleteFile(const char *filename);

  // gz OTA 用: AT+CFSINIT + ファイルサイズ取得（戻り値: サイズ, -1=失敗）
  int fileOpen(const char *filename);
  // gz OTA 用: 指定オフセットからチャンクを読む（戻り値: 読んだバイト数, -1=失敗）
  int fileReadChunk(const char *filename, int offset, uint8_t *buf, int maxLen);
  // gz OTA 用: AT+CFSTERM
  void fileClose();

private:
  TinyGsm _modem{SerialAT};
  unsigned long _lastFailMs = 0;

  void uploadCert(const char *filename, const char *pem);
};

extern Lte lte;
