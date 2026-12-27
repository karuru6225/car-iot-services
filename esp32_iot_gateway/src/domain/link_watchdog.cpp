#include "link_watchdog.h"

bool LinkWatchdog::onCycle(bool allSent, uint32_t nowMs)
{
  if (allSent)
  {
    _stalledCycles = 0;
    return false;
  }

  if (_stalledCycles < STALL_CYCLES)
    _stalledCycles++;
  if (_stalledCycles < STALL_CYCLES)
    return false;

  if (_recoveredOnce && nowMs - _lastRecoveryMs < MIN_RECOVERY_INTERVAL_MS)
    return false;

  _recoveredOnce = true;
  _lastRecoveryMs = nowMs;
  return true;
}
