#pragma once
#include <stdint.h>

// CONTINUOUS系モードの滞在中に送信経路（モデム・MQTT）が固着したことを検知し、
// モデムの電源入れ直しが必要かを判定する。
//
// DEEP_SLEEPでは起床のたびにモデムの電源が入り直るため固着しても次サイクルで直るが、
// CONTINUOUSに留まる間は電源を切る機会がなく、固着すると抜けるまで送信が止まり続ける。
// 圏外・GPRS切断・MQTT接続不可を個別に見分けず「flush後も未送信が残ったか」だけで判定する。
class LinkWatchdog
{
public:
  // 連続でこの回数、未送信が残ったら固着とみなす（1回だけの瞬断では電源を切らない）
  static constexpr uint8_t STALL_CYCLES = 2;
  // 本当に圏外のとき毎サイクル再起動しないための最小間隔
  static constexpr uint32_t MIN_RECOVERY_INTERVAL_MS = 15UL * 60UL * 1000UL;

  // 送信サイクルごとにflush()の直後で1回呼ぶ。trueなら呼び出し側がモデムの電源を入れ直す。
  // nowMsはmillis()。約49日での周回をまたいでもよい
  bool onCycle(bool allSent, uint32_t nowMs);

private:
  uint8_t _stalledCycles = 0;
  bool _recoveredOnce = false;
  uint32_t _lastRecoveryMs = 0;
};
