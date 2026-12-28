package info.karuru.cariot.history

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.math.roundToLong

// サーバー（GET /data、infra/lambda_src/query/index.py）から取ったバッテリー1行。
data class BatterySample(
    val tsMillis: Long,
    val main: Float?,
    val sub: Float?,
    val ah: Float?,
    val temp: Float?,
)

// グラフ描画用に派生値を足した1点。
// segmentStart=true の点では直前の点と線をつながない（欠損区間をまたいで直線で
// 補間すると、実際には無かった推移があったように見えるため）。
data class BatteryHistoryPoint(
    val tsMillis: Long,
    val main: Float?,
    val sub: Float?,
    val ah: Float?,
    val temp: Float?,
    val currentA: Float?,
    val powerW: Float?,
    val segmentStart: Boolean,
)

enum class QueryState { RUNNING, SUCCEEDED, FAILED }

// 純粋ロジック（TDD対象）。HTTPやAndroid APIには触れない。
object BatteryHistory {
  private val json = Json { ignoreUnknownKeys = true }
  private val blePattern = Regex("^car-iot-([0-9a-f]{6})$")

  private const val MIN_GAP_MILLIS = 15 * 60_000L
  private const val GAP_MEDIAN_FACTOR = 5

  // BLE名(car-iot-{MAC上位6桁}) → sensor_data の device_id(esp32-gw-{MAC12桁}) の前方一致文字列。
  // 6桁から12桁は逆算できないため前方一致で絞る（car_mcp/config.pyのderive_obd_device_idの逆向き）。
  fun thingPrefixFor(bleName: String): String? {
    val m = blePattern.matchEntire(bleName.lowercase()) ?: return null
    return "esp32-gw-${m.groupValues[1]}"
  }

  fun parseRows(body: String, thingPrefix: String): List<BatterySample> {
    val root = parseObject(body) ?: return emptyList()
    val data = runCatching { root["data"]?.jsonArray }.getOrNull() ?: return emptyList()
    return data.mapNotNull { el ->
      val o = el as? JsonObject ?: return@mapNotNull null
      if (o.string("type") != "battery") return@mapNotNull null
      val dev = o.string("device_id") ?: return@mapNotNull null
      if (!dev.lowercase().startsWith(thingPrefix)) return@mapNotNull null
      val ts = o.string("ts")?.let(::parseTs) ?: return@mapNotNull null
      BatterySample(
          tsMillis = ts,
          main = o.float("main"),
          sub = o.float("sub"),
          ah = o.float("ah"),
          temp = o.float("temp"),
      )
    }.sortedBy { it.tsMillis }
  }

  // 電流はセンサーの瞬間値(current列)ではなく、隣接行のah差分÷経過時間で出す。
  // Grafanaの「充放電流」パネルと同じ算出で、瞬間値より区間平均の方がノイズが少ない。
  // サーバー側の間引き後でも「その区間の平均電流」として意味が保たれる。
  fun derive(samples: List<BatterySample>, gapMillis: Long): List<BatteryHistoryPoint> {
    return samples.mapIndexed { i, s ->
      val prev = samples.getOrNull(i - 1)
      val dt = prev?.let { s.tsMillis - it.tsMillis }
      val segmentStart = dt == null || dt > gapMillis
      val current = if (!segmentStart && dt!! > 0 && prev.ah != null && s.ah != null) {
        (s.ah - prev.ah) / (dt / 3_600_000f)
      } else {
        null
      }
      BatteryHistoryPoint(
          tsMillis = s.tsMillis,
          main = s.main,
          sub = s.sub,
          ah = s.ah,
          temp = s.temp,
          currentA = current,
          powerW = if (current != null && s.sub != null) current * s.sub else null,
          segmentStart = segmentStart,
      )
    }
  }

  // 送信間隔は動作モード（常時/スリープ）やサーバー側の間引きで変わるため固定値にしない。
  // 間隔の中央値の5倍を「欠損」とみなし、15分を下限にする。
  fun gapThreshold(samples: List<BatterySample>): Long {
    if (samples.size < 2) return MIN_GAP_MILLIS
    val intervals = samples.zipWithNext { a, b -> b.tsMillis - a.tsMillis }.sorted()
    val median = intervals[intervals.size / 2]
    return maxOf(median * GAP_MEDIAN_FACTOR, MIN_GAP_MILLIS)
  }

  fun chargePercent(ah: Float, capacityAh: Float): Float? =
      if (capacityAh > 0f) ah / capacityAh * 100f else null

  // Grafana「充電量」パネルの ROUND(ah / divisor_amp * 12) * 5 * 60 と同じ式（5分単位）。
  fun remainingSeconds(ah: Float, assumedCurrentA: Float): Long? {
    if (assumedCurrentA <= 0f) return null
    if (ah <= 0f) return 0L
    return (ah / assumedCurrentA * 12f).roundToLong() * 5 * 60
  }

  fun parseExecutionId(body: String): String? = parseObject(body)?.string("execution_id")

  fun parseQueryState(body: String): QueryState = when (parseObject(body)?.string("status")) {
    "RUNNING", "QUEUED" -> QueryState.RUNNING
    "SUCCEEDED" -> QueryState.SUCCEEDED
    else -> QueryState.FAILED
  }

  private fun parseObject(body: String): JsonObject? =
      runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

  private fun parseTs(s: String): Long? = try {
    Instant.parse(s).toEpochMilli()
  } catch (e: DateTimeParseException) {
    null
  }

  private fun JsonObject.prim(key: String): JsonPrimitive? {
    val el: JsonElement = this[key] ?: return null
    if (el is JsonNull) return null
    return runCatching { el.jsonPrimitive }.getOrNull()
  }

  private fun JsonObject.string(key: String): String? = prim(key)?.takeIf { it.isString }?.content

  private fun JsonObject.float(key: String): Float? = prim(key)?.floatOrNull
}
