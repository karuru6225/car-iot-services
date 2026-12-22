package info.karuru.cariot.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val T0 = 1_766_361_600_000L // 2025-12-22T00:00:00Z

private fun sample(min: Long, ah: Float?, sub: Float? = 13.0f, main: Float? = 12.5f, temp: Float? = 25f) =
    BatterySample(tsMillis = T0 + min * MIN, main = main, sub = sub, ah = ah, temp = temp)

class ThingPrefixTest {
  @Test
  fun `BLE名からThing名の前方一致文字列を作る`() {
    assertEquals("esp32-gw-aca704", BatteryHistory.thingPrefixFor("car-iot-aca704"))
  }

  @Test
  fun `大文字のBLE名は小文字に揃える`() {
    assertEquals("esp32-gw-aca704", BatteryHistory.thingPrefixFor("car-iot-ACA704"))
  }

  @Test
  fun `想定外の名前はnull`() {
    assertNull(BatteryHistory.thingPrefixFor(""))
    assertNull(BatteryHistory.thingPrefixFor("car-iot-xyz"))
    assertNull(BatteryHistory.thingPrefixFor("other-aca704"))
  }
}

class ParseRowsTest {
  private val body = """
    {"execution_id":"e","status":"SUCCEEDED","labels":{},"data":[
      {"ts":"2025-12-22T00:10:00Z","type":"battery","device_id":"esp32-gw-aca7043d0a8c",
       "main":12.5,"sub":13.2,"current":1.0,"power":13.2,"temp":25.5,"ah":100.0},
      {"ts":"2025-12-22T00:00:00Z","type":"battery","device_id":"esp32-gw-aca7043d0a8c",
       "main":12.4,"sub":13.1,"current":null,"power":null,"temp":null,"ah":99.5},
      {"ts":"2025-12-22T00:05:00Z","type":"battery","device_id":"esp32-gw-e072a1e60480",
       "main":12.0,"sub":12.0,"temp":20.0,"ah":50.0},
      {"ts":"2025-12-22T00:06:00Z","type":"thermometer","device_id":"esp32-gw-aca7043d0a8c",
       "temp":20.0}
    ]}
  """.trimIndent()

  @Test
  fun `前方一致するデバイスのbattery行だけを時刻順で返す`() {
    val rows = BatteryHistory.parseRows(body, "esp32-gw-aca704")
    assertEquals(2, rows.size)
    assertEquals(T0, rows[0].tsMillis)
    assertEquals(T0 + 10 * MIN, rows[1].tsMillis)
    assertEquals(99.5f, rows[0].ah!!, 1e-6f)
    assertEquals(13.2f, rows[1].sub!!, 1e-6f)
  }

  @Test
  fun `nullの列はnullのまま`() {
    val rows = BatteryHistory.parseRows(body, "esp32-gw-aca704")
    assertNull(rows[0].temp)
  }

  @Test
  fun `tsが壊れた行は捨てる`() {
    val bad = """{"data":[{"ts":"broken","type":"battery","device_id":"esp32-gw-aca704","ah":1.0}]}"""
    assertTrue(BatteryHistory.parseRows(bad, "esp32-gw-aca704").isEmpty())
  }
}

class DeriveTest {
  @Test
  fun `ah差分と経過時間から平均電流と電力を出す`() {
    // 30分で+2Ah → +4A（充電）。電力は sub × A（Grafanaの充放電流パネルと同じ）
    val pts = BatteryHistory.derive(listOf(sample(0, 100f), sample(30, 102f, sub = 13.5f)), gapMillis = 60 * MIN)
    assertNull(pts[0].currentA)
    assertEquals(4.0f, pts[1].currentA!!, 1e-4f)
    assertEquals(54.0f, pts[1].powerW!!, 1e-3f)
  }

  @Test
  fun `放電は負の電流になる`() {
    val pts = BatteryHistory.derive(listOf(sample(0, 100f), sample(60, 99f)), gapMillis = 120 * MIN)
    assertEquals(-1.0f, pts[1].currentA!!, 1e-4f)
  }

  @Test
  fun `間隔が閾値を超えたら線を切り電流も出さない`() {
    val pts = BatteryHistory.derive(
        listOf(sample(0, 100f), sample(5, 100.1f), sample(200, 90f)),
        gapMillis = 30 * MIN,
    )
    assertTrue(pts[0].segmentStart)
    assertFalse(pts[1].segmentStart)
    assertTrue(pts[2].segmentStart)
    assertNull(pts[2].currentA)
  }

  @Test
  fun `ahが欠けている行の電流はnull`() {
    val pts = BatteryHistory.derive(listOf(sample(0, 100f), sample(5, null)), gapMillis = 30 * MIN)
    assertNull(pts[1].currentA)
  }

  @Test
  fun `同時刻の行では割り算しない`() {
    val pts = BatteryHistory.derive(listOf(sample(0, 100f), sample(0, 101f)), gapMillis = 30 * MIN)
    assertNull(pts[1].currentA)
  }
}

class GapThresholdTest {
  @Test
  fun `中央値の間隔の5倍を閾値にする`() {
    // 間隔はすべて10分 → 50分
    val s = (0L..5L).map { sample(it * 10, 1f) }
    assertEquals(50 * MIN, BatteryHistory.gapThreshold(s))
  }

  @Test
  fun `短い間隔でも15分を下限にする`() {
    val s = (0L..5L).map { sample(it, 1f) }
    assertEquals(15 * MIN, BatteryHistory.gapThreshold(s))
  }

  @Test
  fun `点が2つ未満なら下限値`() {
    assertEquals(15 * MIN, BatteryHistory.gapThreshold(listOf(sample(0, 1f))))
  }
}

class ChargeTest {
  @Test
  fun `充電率は容量に対する割合`() {
    assertEquals(50f, BatteryHistory.chargePercent(100f, 200f)!!, 1e-4f)
  }

  @Test
  fun `容量が0以下ならnull`() {
    assertNull(BatteryHistory.chargePercent(100f, 0f))
  }

  @Test
  fun `残り時間は5分単位に丸める（Grafanaと同じ式）`() {
    // 100Ah / 14A = 7.142..h → ×12 = 85.7 → 86 × 5分 = 430分
    assertEquals(430L * 60, BatteryHistory.remainingSeconds(100f, 14f))
  }

  @Test
  fun `ahが負なら残り時間は0`() {
    assertEquals(0L, BatteryHistory.remainingSeconds(-3f, 14f))
  }

  @Test
  fun `想定電流が0以下ならnull`() {
    assertNull(BatteryHistory.remainingSeconds(100f, 0f))
  }
}

class ApiResponseTest {
  @Test
  fun `投入レスポンスからexecution_idを取り出す`() {
    assertEquals("abc", BatteryHistory.parseExecutionId("""{"execution_id":"abc","status":"RUNNING"}"""))
    assertNull(BatteryHistory.parseExecutionId("""{"error":"x"}"""))
    assertNull(BatteryHistory.parseExecutionId("not json"))
  }

  @Test
  fun `ポーリングの状態を分類する`() {
    assertEquals(QueryState.RUNNING, BatteryHistory.parseQueryState("""{"status":"RUNNING"}"""))
    assertEquals(QueryState.RUNNING, BatteryHistory.parseQueryState("""{"status":"QUEUED"}"""))
    assertEquals(QueryState.SUCCEEDED, BatteryHistory.parseQueryState("""{"status":"SUCCEEDED","data":[]}"""))
    assertEquals(QueryState.FAILED, BatteryHistory.parseQueryState("""{"status":"FAILED","error":"x"}"""))
    assertEquals(QueryState.FAILED, BatteryHistory.parseQueryState("""{"error":"boom"}"""))
  }
}
