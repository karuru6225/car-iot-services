package info.karuru.cariot.ui.battery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

private const val AXIS_LABEL_TEMPLATE = "-00.0%"

data class ChartSeries(
    val values: List<Float?>,
    val color: Color,
    val dashed: Boolean = false,
)

// 横軸の目盛り。interval ごとに地方時の区切り（0時・6時など）へ揃えて刻む。
data class TimeAxis(
    val startMillis: Long,
    val endMillis: Long,
    val intervalHours: Long,
    val labelFormat: DateTimeFormatter,
)

// 履歴グラフ。PipSparklineと同じくCanvasで自前描画する（依存を増やさないため、
// また計器盤ベースのデザインにチャートライブラリの既定スタイルが馴染まないため）。
//
// 縦軸はデータ自身の最小/最大に合わせ、minSpan（メーターレンジの2%、DESIGN.md 9章）を
// 下限の振れ幅として確保する。横軸は選んだ期間の全幅を取り、データの無い区間は
// 空白のまま見せる（端までデータで引き伸ばすと欠損に気づけない）。
//
// 軸の数字は sp 指定の文字スタイルで描く。dp で描くと端末の文字拡大に追従せず、
// 周りの文字とちぐはぐになるため（~/.claude/UI_DESIGN.md 9章）。
@Composable
fun TimeSeriesChart(
    times: List<Long>,
    segmentStarts: List<Boolean>,
    series: List<ChartSeries>,
    axis: TimeAxis,
    minSpan: Float,
    valueLabel: (Float) -> String,
    modifier: Modifier = Modifier,
    zeroLine: Boolean = false,
) {
  val measurer = rememberTextMeasurer()
  // labelSmall の広い字間は見出し用。軸の数字に使うと「1 8 : 0 0」と間延びするため詰める
  val labelStyle = MaterialTheme.typography.labelSmall.copy(
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      letterSpacing = 0.5.sp,
  )
  // outlineVariant はカード面とほぼ同色(1.03〜1.06:1)で見えない。補助線は値を読む
  // ためのものではないので 3:1 は要らないが、存在は分かる程度(約1.55:1)に出す
  val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
  val axisColor = MaterialTheme.colorScheme.outline
  val zone = ZoneId.systemDefault()

  Canvas(modifier = modifier.fillMaxWidth().height(150.dp)) {
    val all = series.flatMap { s -> s.values.filterNotNull() }
    var lo = all.minOrNull() ?: 0f
    var hi = all.maxOrNull() ?: 1f
    if (zeroLine) {
      lo = minOf(lo, 0f)
      hi = maxOf(hi, 0f)
    }
    if (hi - lo < minSpan) {
      val mid = (hi + lo) / 2f
      lo = mid - minSpan / 2f
      hi = mid + minSpan / 2f
    }
    val step = niceStep((hi - lo) / 3f)
    lo = floor(lo / step) * step
    hi = ceil(hi / step) * step
    val ticks = generateSequence(lo) { it + step }.takeWhile { it <= hi + step / 2f }.toList()

    // 左余白は全グラフ共通の雛形文字列の幅で決める。グラフごとに数字の幅へ合わせると
    // 縦に並んだカード間で時刻の位置がずれ、同じ時刻を見比べにくくなるため。
    // 文字拡大で幅が変わるので固定dpではなく実測する
    val tickLabels = ticks.map { measurer.measure(valueLabel(it), labelStyle) }
    val left = maxOf(
        measurer.measure(AXIS_LABEL_TEMPLATE, labelStyle).size.width,
        tickLabels.maxOf { it.size.width },
    ) + 6.dp.toPx()
    val timeLabelHeight = measurer.measure("0", labelStyle).size.height
    val bottom = size.height - timeLabelHeight - 4.dp.toPx()
    val top = timeLabelHeight / 2f
    val width = size.width - left
    val span = (axis.endMillis - axis.startMillis).toFloat()

    fun x(t: Long) = left + (t - axis.startMillis) / span * width
    fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)

    // 横の目盛り線と数字
    ticks.forEachIndexed { i, v ->
      val yy = y(v)
      val isZero = zeroLine && abs(v) < step / 1000f
      drawLine(
          color = if (isZero) axisColor else gridColor,
          start = Offset(left, yy),
          end = Offset(size.width, yy),
          strokeWidth = if (isZero) 1.5.dp.toPx() else 1.dp.toPx(),
      )
      val lbl = tickLabels[i]
      drawText(lbl, topLeft = Offset(left - lbl.size.width - 4.dp.toPx(), yy - lbl.size.height / 2f))
    }

    // 縦の目盛り（地方時の区切りに揃える）
    var tick = Instant.ofEpochMilli(axis.startMillis).atZone(zone).truncatedTo(ChronoUnit.DAYS)
    while (tick.toInstant().toEpochMilli() <= axis.startMillis) tick = tick.plusHours(axis.intervalHours)
    var lastLabelRight = Float.NEGATIVE_INFINITY
    while (tick.toInstant().toEpochMilli() < axis.endMillis) {
      val xx = x(tick.toInstant().toEpochMilli())
      drawLine(gridColor, Offset(xx, top), Offset(xx, bottom), strokeWidth = 1.dp.toPx())
      val lbl = measurer.measure(axis.labelFormat.format(tick), labelStyle)
      val lx = (xx - lbl.size.width / 2f).coerceIn(left, size.width - lbl.size.width)
      // 文字拡大で数字同士が重なる場合は間引く
      if (lx > lastLabelRight + 4.dp.toPx()) {
        drawText(lbl, topLeft = Offset(lx, bottom + 4.dp.toPx()))
        lastLabelRight = lx + lbl.size.width
      }
      tick = tick.plusHours(axis.intervalHours)
    }
    drawLine(axisColor, Offset(left, bottom), Offset(size.width, bottom), strokeWidth = 1.dp.toPx())

    // 系列
    series.forEach { s ->
      val path = Path()
      var penDown = false
      var lonePoint: Offset? = null
      val dots = mutableListOf<Offset>()
      times.indices.forEach { i ->
        val v = s.values.getOrNull(i)
        if (v == null || segmentStarts.getOrElse(i) { true }) {
          lonePoint?.let(dots::add)
          penDown = false
          lonePoint = null
        }
        if (v == null) return@forEach
        val p = Offset(x(times[i]), y(v))
        if (penDown) {
          path.lineTo(p.x, p.y)
          lonePoint = null
        } else {
          path.moveTo(p.x, p.y)
          penDown = true
          lonePoint = p
        }
      }
      lonePoint?.let(dots::add)
      drawPath(
          path,
          color = s.color,
          style = Stroke(
              width = 2.dp.toPx(),
              cap = StrokeCap.Round,
              join = StrokeJoin.Round,
              pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null,
          ),
      )
      // 前後とつながらない孤立点は線にならないので点で示す
      dots.forEach { drawCircle(s.color, radius = 2.dp.toPx(), center = it) }
    }
  }
}

// 1・2・5 系列のキリのいい刻み幅（目盛りに半端な数字を並べないため）
private fun niceStep(raw: Float): Float {
  if (raw <= 0f) return 1f
  val exp = floor(log10(raw.toDouble()))
  val base = 10.0.pow(exp)
  val f = raw / base
  val nice = when {
    f <= 1.0 -> 1.0
    f <= 2.0 -> 2.0
    f <= 5.0 -> 5.0
    else -> 10.0
  }
  return (nice * base).toFloat()
}
