package info.karuru.cariot.history

// 履歴グラフの種類。key は保存用の文字列で、enum名を変えても保存済みの並びが壊れないよう
// 名前とは切り離している。
enum class HistoryChart(val key: String) {
  CHARGE("charge"),
  CURRENT("current"),
  VOLTAGE("voltage"),
  TEMP("temp"),
}

// 並び順・開閉状態の文字列化と並べ替え（純粋ロジック、TDD対象）。
object HistoryLayout {
  private val byKey = HistoryChart.entries.associateBy { it.key }

  fun encodeOrder(order: List<HistoryChart>): String = order.joinToString(",") { it.key }

  // 未知のキー・重複は捨て、保存に無いグラフは既定の順で末尾に足す。
  // グラフを追加・削除した版へ更新しても、保存済みの並びが壊れないようにするため。
  fun decodeOrder(raw: String?): List<HistoryChart> {
    val saved = parse(raw).distinct()
    return saved + HistoryChart.entries.filter { it !in saved }
  }

  fun encodeCollapsed(set: Set<HistoryChart>): String = set.joinToString(",") { it.key }

  fun decodeCollapsed(raw: String?): Set<HistoryChart> = parse(raw).toSet()

  // delta = -1 で上へ、+1 で下へ。端を越える移動は何もしない。
  fun move(order: List<HistoryChart>, chart: HistoryChart, delta: Int): List<HistoryChart> {
    val from = order.indexOf(chart)
    val to = from + delta
    if (from < 0 || to !in order.indices) return order
    return order.toMutableList().apply { add(to, removeAt(from)) }
  }

  private fun parse(raw: String?): List<HistoryChart> =
      raw.orEmpty().split(',').mapNotNull { byKey[it.trim()] }
}
