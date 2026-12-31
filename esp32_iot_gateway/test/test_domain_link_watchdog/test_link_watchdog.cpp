#include <unity.h>
#include "domain/link_watchdog.h"

static const uint32_t CYCLE_MS = 5UL * 60UL * 1000UL;

void setUp() {}
void tearDown() {}

void test_healthy_never_recovers()
{
  LinkWatchdog w;
  for (uint32_t i = 0; i < 100; i++)
    TEST_ASSERT_FALSE(w.onCycle(true, i * CYCLE_MS));
}

void test_single_failure_does_not_recover()
{
  LinkWatchdog w;
  TEST_ASSERT_FALSE(w.onCycle(false, 0));
  TEST_ASSERT_FALSE(w.onCycle(true, CYCLE_MS));
  TEST_ASSERT_FALSE(w.onCycle(false, 2 * CYCLE_MS)); // 連続していないので数え直し
}

void test_second_consecutive_failure_recovers()
{
  LinkWatchdog w;
  TEST_ASSERT_FALSE(w.onCycle(false, 0));
  TEST_ASSERT_TRUE(w.onCycle(false, CYCLE_MS));
}

void test_retries_every_15min_while_stalled()
{
  LinkWatchdog w;
  w.onCycle(false, 0);
  TEST_ASSERT_TRUE(w.onCycle(false, 1 * CYCLE_MS));
  TEST_ASSERT_FALSE(w.onCycle(false, 2 * CYCLE_MS));
  TEST_ASSERT_FALSE(w.onCycle(false, 3 * CYCLE_MS));
  TEST_ASSERT_TRUE(w.onCycle(false, 4 * CYCLE_MS));
  TEST_ASSERT_FALSE(w.onCycle(false, 5 * CYCLE_MS));
}

void test_interval_holds_across_brief_recovery()
{
  LinkWatchdog w;
  w.onCycle(false, 0);
  TEST_ASSERT_TRUE(w.onCycle(false, 60000));
  TEST_ASSERT_FALSE(w.onCycle(true, 120000));
  TEST_ASSERT_FALSE(w.onCycle(false, 180000));
  TEST_ASSERT_FALSE(w.onCycle(false, 240000)); // 前回から15分未満
}

void test_millis_wraparound()
{
  LinkWatchdog w;
  uint32_t t = 0xFFFFFFFFu - CYCLE_MS;
  w.onCycle(false, t - CYCLE_MS);
  TEST_ASSERT_TRUE(w.onCycle(false, t));
  TEST_ASSERT_FALSE(w.onCycle(false, t + 2 * CYCLE_MS)); // 周回後、10分経過
  TEST_ASSERT_TRUE(w.onCycle(false, t + 3 * CYCLE_MS));  // 15分経過
}

int main(int, char **)
{
  UNITY_BEGIN();
  RUN_TEST(test_healthy_never_recovers);
  RUN_TEST(test_single_failure_does_not_recover);
  RUN_TEST(test_second_consecutive_failure_recovers);
  RUN_TEST(test_retries_every_15min_while_stalled);
  RUN_TEST(test_interval_holds_across_brief_recovery);
  RUN_TEST(test_millis_wraparound);
  return UNITY_END();
}
