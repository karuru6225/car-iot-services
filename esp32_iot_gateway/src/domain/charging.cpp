#include "charging.h"

bool decideCharging(float vMain, float vSub, bool currentlyCharging, const ChargingThresholds &th)
{
  float diff = vSub - vMain;

  // サブ低電圧カット: メイン側の判定より優先し、vMainの値に関係なく止める
  if (currentlyCharging && vSub < th.subMinV)
    return false;

  if (vMain >= 10.0f && !currentlyCharging && vMain < th.startV && diff >= th.minDiff &&
      vSub >= th.subMinV + CHG_SUB_RESUME_HYST_V)
    return true;

  if (vMain >= 10.0f && currentlyCharging && (vMain >= th.stopV || diff < th.minDiff))
    return false;

  return currentlyCharging;
}
