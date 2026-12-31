#include <unity.h>
#include "domain/charging.h"

void setUp(void) {}
void tearDown(void) {}

// startV, stopV, minDiff, subMinV
// 既存のメイン側判定テストはサブ低電圧カットに掛からないよう subMinV を低くしておく
static const ChargingThresholds kTh{11.7f, 12.5f, 0.3f, 11.0f};
// サブ低電圧カットのテスト用（subMinV=12.9V、ONに戻るのは 12.9+0.1=13.0V 以上）
static const ChargingThresholds kThSub{11.7f, 12.5f, 0.3f, 12.9f};

static void test_turns_on_when_below_start_voltage_with_enough_diff(void)
{
  // vMain=11.5V(<startV) sub-main=0.5V(>=minDiff)
  bool result = decideCharging(11.5f, 12.0f, false, kTh);
  TEST_ASSERT_TRUE(result);
}

static void test_stays_off_when_diff_insufficient(void)
{
  // vMain=11.5V(<startV) だが sub-main=0.1V(<minDiff)
  bool result = decideCharging(11.5f, 11.6f, false, kTh);
  TEST_ASSERT_FALSE(result);
}

static void test_stays_off_when_vmain_not_below_start(void)
{
  // vMain=11.8V(>=startV)
  bool result = decideCharging(11.8f, 12.5f, false, kTh);
  TEST_ASSERT_FALSE(result);
}

static void test_turns_off_when_vmain_reaches_stop_voltage(void)
{
  // vMain=12.6V(>=stopV)
  bool result = decideCharging(12.6f, 12.8f, true, kTh);
  TEST_ASSERT_FALSE(result);
}

static void test_turns_off_when_diff_drops_below_min(void)
{
  // vMain=12.0V(<stopV) だが sub-main=0.2V(<minDiff)
  bool result = decideCharging(12.0f, 12.2f, true, kTh);
  TEST_ASSERT_FALSE(result);
}

static void test_stays_on_when_neither_stop_condition_met(void)
{
  // vMain=12.0V(<stopV) かつ sub-main=0.5V(>=minDiff)
  bool result = decideCharging(12.0f, 12.5f, true, kTh);
  TEST_ASSERT_TRUE(result);
}

static void test_stays_charging_unchanged_when_vmain_below_10v_while_on(void)
{
  // センサー異常/未接続相当（vMain<10V）は両方向とも状態を変えない
  bool result = decideCharging(5.0f, 12.0f, true, kTh);
  TEST_ASSERT_TRUE(result);
}

static void test_stays_off_when_vmain_below_10v_while_off(void)
{
  bool result = decideCharging(5.0f, 12.0f, false, kTh);
  TEST_ASSERT_FALSE(result);
}

static void test_turns_off_when_vsub_below_sub_min(void)
{
  // メイン側の停止条件（vMain<stopV, diff>=minDiff）は満たしていないが vSub=12.85V(<12.9V)
  bool result = decideCharging(11.5f, 12.85f, true, kThSub);
  TEST_ASSERT_FALSE(result);
}

static void test_sub_cut_applies_even_when_vmain_below_10v(void)
{
  // vMain<10V（センサー異常相当）でもサブ保護は優先して止める
  bool result = decideCharging(5.0f, 12.5f, true, kThSub);
  TEST_ASSERT_FALSE(result);
}

static void test_stays_on_when_vsub_at_sub_min(void)
{
  // vSub=12.9V ちょうどは停止しない（未満で停止）
  bool result = decideCharging(11.5f, 12.9f, true, kThSub);
  TEST_ASSERT_TRUE(result);
}

static void test_stays_off_when_vsub_within_resume_hysteresis(void)
{
  // vSub=12.95V は subMinV 以上だが復帰しきい値 13.0V 未満なのでONにしない
  bool result = decideCharging(11.5f, 12.95f, false, kThSub);
  TEST_ASSERT_FALSE(result);
}

static void test_turns_on_when_vsub_above_resume_threshold(void)
{
  // vSub=13.05V(>=13.0V) なら他の条件次第でONに戻る
  bool result = decideCharging(11.5f, 13.05f, false, kThSub);
  TEST_ASSERT_TRUE(result);
}

int main(int argc, char **argv)
{
  (void)argc;
  (void)argv;
  UNITY_BEGIN();
  RUN_TEST(test_turns_on_when_below_start_voltage_with_enough_diff);
  RUN_TEST(test_stays_off_when_diff_insufficient);
  RUN_TEST(test_stays_off_when_vmain_not_below_start);
  RUN_TEST(test_turns_off_when_vmain_reaches_stop_voltage);
  RUN_TEST(test_turns_off_when_diff_drops_below_min);
  RUN_TEST(test_stays_on_when_neither_stop_condition_met);
  RUN_TEST(test_stays_charging_unchanged_when_vmain_below_10v_while_on);
  RUN_TEST(test_stays_off_when_vmain_below_10v_while_off);
  RUN_TEST(test_turns_off_when_vsub_below_sub_min);
  RUN_TEST(test_sub_cut_applies_even_when_vmain_below_10v);
  RUN_TEST(test_stays_on_when_vsub_at_sub_min);
  RUN_TEST(test_stays_off_when_vsub_within_resume_hysteresis);
  RUN_TEST(test_turns_on_when_vsub_above_resume_threshold);
  return UNITY_END();
}
