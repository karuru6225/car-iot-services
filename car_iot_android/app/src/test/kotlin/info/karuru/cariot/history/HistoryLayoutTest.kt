package info.karuru.cariot.history

import info.karuru.cariot.history.HistoryChart.CHARGE
import info.karuru.cariot.history.HistoryChart.CURRENT
import info.karuru.cariot.history.HistoryChart.TEMP
import info.karuru.cariot.history.HistoryChart.VOLTAGE
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryLayoutTest {
  private val default = listOf(CHARGE, CURRENT, VOLTAGE, TEMP)

  @Test
  fun `未保存なら既定の順`() {
    assertEquals(default, HistoryLayout.decodeOrder(null))
    assertEquals(default, HistoryLayout.decodeOrder(""))
  }

  @Test
  fun `保存した順を復元する`() {
    val order = listOf(TEMP, CHARGE, VOLTAGE, CURRENT)
    assertEquals(order, HistoryLayout.decodeOrder(HistoryLayout.encodeOrder(order)))
  }

  @Test
  fun `未知のキーと重複は捨て、足りないものは既定の順で末尾に足す`() {
    // 将来グラフを追加・削除しても保存済みの並びが壊れないようにする
    assertEquals(
        listOf(VOLTAGE, CHARGE, CURRENT, TEMP),
        HistoryLayout.decodeOrder("voltage,unknown,charge,voltage"),
    )
  }

  @Test
  fun `上へ移動`() {
    assertEquals(listOf(CURRENT, CHARGE, VOLTAGE, TEMP), HistoryLayout.move(default, CURRENT, -1))
  }

  @Test
  fun `下へ移動`() {
    assertEquals(listOf(CHARGE, CURRENT, TEMP, VOLTAGE), HistoryLayout.move(default, VOLTAGE, +1))
  }

  @Test
  fun `端を越える移動は何もしない`() {
    assertEquals(default, HistoryLayout.move(default, CHARGE, -1))
    assertEquals(default, HistoryLayout.move(default, TEMP, +1))
  }

  @Test
  fun `閉じたグラフの集合を往復できる`() {
    val set = setOf(CURRENT, TEMP)
    assertEquals(set, HistoryLayout.decodeCollapsed(HistoryLayout.encodeCollapsed(set)))
    assertEquals(emptySet<HistoryChart>(), HistoryLayout.decodeCollapsed(null))
    assertEquals(setOf(TEMP), HistoryLayout.decodeCollapsed("temp,bogus"))
  }
}
