package info.karuru.cariot.history

import android.content.Context

private const val PREFS_NAME = "battery_prefs"
private const val KEY_CAPACITY_AH = "capacity_ah"
private const val KEY_ASSUMED_CURRENT_A = "assumed_current_a"
private const val KEY_CHART_ORDER = "chart_order"
private const val KEY_COLLAPSED = "collapsed_charts"

// Grafana「充電量」パネルの容量(200Ah固定)と divisor_amp(1/4/14/30A、既定14A)に合わせる。
const val DEFAULT_CAPACITY_AH = 200f
const val DEFAULT_ASSUMED_CURRENT_A = 14f
val ASSUMED_CURRENT_CHOICES = listOf(1f, 4f, 14f, 30f)
val CAPACITY_CHOICES = listOf(50f, 100f, 150f, 200f, 300f)

data class BatterySettings(
    val capacityAh: Float = DEFAULT_CAPACITY_AH,
    val assumedCurrentA: Float = DEFAULT_ASSUMED_CURRENT_A,
    val chartOrder: List<HistoryChart> = HistoryLayout.decodeOrder(null),
    // 既定は全部開く。閉じたものだけを保存する
    val collapsed: Set<HistoryChart> = emptySet(),
)

class BatterySettingsStore(context: Context) {
  private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun load(): BatterySettings = BatterySettings(
      capacityAh = prefs.getFloat(KEY_CAPACITY_AH, DEFAULT_CAPACITY_AH),
      assumedCurrentA = prefs.getFloat(KEY_ASSUMED_CURRENT_A, DEFAULT_ASSUMED_CURRENT_A),
      chartOrder = HistoryLayout.decodeOrder(prefs.getString(KEY_CHART_ORDER, null)),
      collapsed = HistoryLayout.decodeCollapsed(prefs.getString(KEY_COLLAPSED, null)),
  )

  fun save(s: BatterySettings) {
    prefs.edit()
        .putFloat(KEY_CAPACITY_AH, s.capacityAh)
        .putFloat(KEY_ASSUMED_CURRENT_A, s.assumedCurrentA)
        .putString(KEY_CHART_ORDER, HistoryLayout.encodeOrder(s.chartOrder))
        .putString(KEY_COLLAPSED, HistoryLayout.encodeCollapsed(s.collapsed))
        .apply()
  }
}
