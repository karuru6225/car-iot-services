package info.karuru.cariot.ui.battery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.karuru.cariot.auth.AuthStore
import info.karuru.cariot.history.ASSUMED_CURRENT_CHOICES
import info.karuru.cariot.history.BatteryHistory
import info.karuru.cariot.history.BatteryHistoryPoint
import info.karuru.cariot.history.BatteryHistoryRepository
import info.karuru.cariot.history.BatterySettings
import info.karuru.cariot.history.BatterySettingsStore
import info.karuru.cariot.history.CAPACITY_CHOICES
import info.karuru.cariot.history.HistoryChart
import info.karuru.cariot.history.HistoryLayout
import info.karuru.cariot.history.HistoryRange
import info.karuru.cariot.history.HistoryState
import info.karuru.cariot.state.CarIotState
import info.karuru.cariot.ui.meter.AutoSizeValueText
import info.karuru.cariot.upload.UploadStatusStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

private fun axisFor(range: HistoryRange, endMillis: Long): TimeAxis {
  val start = endMillis - range.duration.toMillis()
  return when (range) {
    HistoryRange.H24 -> TimeAxis(start, endMillis, 6, DateTimeFormatter.ofPattern("H:mm"))
    HistoryRange.D7 -> TimeAxis(start, endMillis, 24, DateTimeFormatter.ofPattern("M/d"))
    HistoryRange.D30 -> TimeAxis(start, endMillis, 24 * 7, DateTimeFormatter.ofPattern("M/d"))
  }
}

// バッテリータブ下段の「履歴」。上段の計測値はBLE接続中の生値、こちらはサーバーに
// 蓄積された値で、接続していなくても見られる。出どころが違うことを見出しで明示する。
//
// 表示する系列はGrafana（claude-opentelemetryのiot-monitorダッシュボード）の
// バッテリー系パネルに対応させている（docs/car_iot_android_plan.md Phase 10）。
@Composable
fun BatteryHistorySection(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val authStore = remember { AuthStore(context.applicationContext) }
  val settingsStore = remember { BatterySettingsStore(context.applicationContext) }
  var settings by remember { mutableStateOf(settingsStore.load()) }
  var range by rememberSaveable { mutableStateOf(HistoryRange.H24) }
  var reordering by rememberSaveable { mutableStateOf(false) }
  fun update(s: BatterySettings) {
    settings = s
    settingsStore.save(s)
  }

  val connectedName by CarIotState.deviceName.collectAsStateWithLifecycle()
  // 未接続でも履歴は見られるよう、最後に接続したESP32の名前で代用する
  val savedName = remember { UploadStatusStore(context).lastDeviceId() }
  val bleName = connectedName.ifEmpty { savedName }
  val states by BatteryHistoryRepository.states.collectAsStateWithLifecycle()
  val state = states[range] ?: HistoryState()

  LaunchedEffect(range, bleName) {
    BatteryHistoryRepository.loadIfAbsent(range, bleName, authStore)
  }

  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
          "履歴（サーバー）",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
      )
      state.fetchedAtMillis?.let {
        Text(
            "${clockFormat.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))} 取得",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      // 並べ替え中はグラフを畳んで見出しだけにする（縦に長いままだと動かした先が見えない）
      IconButton(onClick = { reordering = !reordering }) {
        if (reordering) {
          Icon(Icons.Filled.Check, contentDescription = "並べ替えを終了")
        } else {
          Icon(Icons.Filled.SwapVert, contentDescription = "グラフを並べ替え")
        }
      }
      Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (state.loading) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          IconButton(onClick = { BatteryHistoryRepository.refresh(range, bleName, authStore) }) {
            Icon(Icons.Filled.Refresh, contentDescription = "履歴を更新")
          }
        }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      HistoryRange.entries.forEach { r ->
        FilterChip(selected = r == range, onClick = { range = r }, label = { Text(r.label) })
      }
    }

    state.error?.let {
      Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }

    val points = state.points
    when {
      points == null -> if (state.loading) {
        Text("取得中…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      points.isEmpty() -> Text(
          "この期間のデータはありません",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      else -> {
        // 横軸の右端は取得時刻。グラフを開いたままでも軸がずれないよう固定する
        val axis = axisFor(range, state.fetchedAtMillis ?: points.last().tsMillis)
        val order = settings.chartOrder
        order.forEachIndexed { i, chart ->
          val controls = CardControls(
              expanded = !reordering && chart !in settings.collapsed,
              onToggle = {
                val c = settings.collapsed
                update(settings.copy(collapsed = if (chart in c) c - chart else c + chart))
              },
              reordering = reordering,
              onMoveUp = if (i > 0) {
                { update(settings.copy(chartOrder = HistoryLayout.move(order, chart, -1))) }
              } else {
                null
              },
              onMoveDown = if (i < order.lastIndex) {
                { update(settings.copy(chartOrder = HistoryLayout.move(order, chart, +1))) }
              } else {
                null
              },
          )
          key(chart) {
            when (chart) {
              HistoryChart.CHARGE -> ChargeCard(points, axis, settings, controls) { update(it) }
              HistoryChart.CURRENT -> CurrentCard(points, axis, controls)
              HistoryChart.VOLTAGE -> VoltageCard(points, axis, controls)
              HistoryChart.TEMP -> TempCard(points, axis, controls)
            }
          }
        }
      }
    }
  }
}

// アコーディオンの開閉と並べ替えの操作。
data class CardControls(
    val expanded: Boolean,
    val onToggle: () -> Unit,
    val reordering: Boolean,
    // null は端にいて、その方向へは動かせないことを表す
    val onMoveUp: (() -> Unit)?,
    val onMoveDown: (() -> Unit)?,
)

// 見出し（名前＋最新値）は常に出し、グラフと補足は開いたときだけ出す。
// 閉じても最新値は読めるので、よく見るものだけ開いておく使い方ができる。
@Composable
private fun HistoryCard(
    label: String,
    value: String?,
    unit: String,
    controls: CardControls,
    sub: @Composable () -> Unit = {},
    chart: @Composable () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = if (controls.reordering) {
            Modifier
          } else {
            Modifier.clickable(onClickLabel = if (controls.expanded) "グラフを閉じる" else "グラフを開く") {
              controls.onToggle()
            }
          },
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
            AutoSizeValueText(
                text = value ?: "--",
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 28.sp),
                color = if (value != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                unit,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
            )
          }
        }
        if (controls.reordering) {
          IconButton(onClick = { controls.onMoveUp?.invoke() }, enabled = controls.onMoveUp != null) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "$label を上へ")
          }
          IconButton(onClick = { controls.onMoveDown?.invoke() }, enabled = controls.onMoveDown != null) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "$label を下へ")
          }
        } else {
          // 見出し全体がタップ領域。アイコンは開閉状態を示すだけなので読み上げ対象から外す
          Icon(
              if (controls.expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      AnimatedVisibility(visible = controls.expanded) {
        Column {
          sub()
          Box(modifier = Modifier.padding(top = 10.dp)) { chart() }
        }
      }
    }
  }
}

@Composable
private fun SubText(text: String) {
  Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun formatRemaining(sec: Long): String = "%d時間%02d分".format(sec / 3600, sec % 3600 / 60)

@Composable
private fun ChargeCard(
    points: List<BatteryHistoryPoint>,
    axis: TimeAxis,
    settings: BatterySettings,
    controls: CardControls,
    onSettingsChange: (BatterySettings) -> Unit,
) {
  val lastAh = points.lastOrNull { it.ah != null }?.ah
  val percent = lastAh?.let { BatteryHistory.chargePercent(it, settings.capacityAh) }
  val remaining = lastAh?.let { BatteryHistory.remainingSeconds(it, settings.assumedCurrentA) }
  HistoryCard(
      label = "充電量",
      value = percent?.let { "%.1f".format(it) },
      unit = "%",
      controls = controls,
      sub = {
        SubText(
            buildString {
              append(lastAh?.let { "%.2f Ah".format(it) } ?: "-- Ah")
              remaining?.let { append(" ・ 残り ${formatRemaining(it)}（%.0fA放電時）".format(settings.assumedCurrentA)) }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          ChoiceButton(
              text = "容量 %.0fAh".format(settings.capacityAh),
              choices = CAPACITY_CHOICES,
              format = { "%.0f Ah".format(it) },
              onSelect = { onSettingsChange(settings.copy(capacityAh = it)) },
          )
          ChoiceButton(
              text = "放電 %.0fA".format(settings.assumedCurrentA),
              choices = ASSUMED_CURRENT_CHOICES,
              format = { "%.0f A".format(it) },
              onSelect = { onSettingsChange(settings.copy(assumedCurrentA = it)) },
          )
        }
      },
  ) {
    TimeSeriesChart(
        times = points.map { it.tsMillis },
        segmentStarts = points.map { it.segmentStart },
        series = listOf(
            ChartSeries(points.map { p -> p.ah?.let { BatteryHistory.chargePercent(it, settings.capacityAh) } }, MaterialTheme.colorScheme.primary),
        ),
        axis = axis,
        minSpan = 2f, // 0〜100% の2%
        valueLabel = { "%.0f%%".format(it) },
    )
  }
}

@Composable
private fun ChoiceButton(text: String, choices: List<Float>, format: (Float) -> String, onSelect: (Float) -> Unit) {
  var open by remember { mutableStateOf(false) }
  Box {
    // 文字はアクセント色にしない。小さな文字にアクセント色を使うとテーマによって
    // 4.5:1 を満たせない（~/.claude/UI_DESIGN.md 8章）
    TextButton(onClick = { open = true }) {
      Text("$text ▾", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      choices.forEach { c ->
        DropdownMenuItem(text = { Text(format(c)) }, onClick = {
          open = false
          onSelect(c)
        })
      }
    }
  }
}

@Composable
private fun CurrentCard(points: List<BatteryHistoryPoint>, axis: TimeAxis, controls: CardControls) {
  val last = points.lastOrNull { it.currentA != null }
  HistoryCard(
      label = "平均電流（充電＋／放電−）",
      value = last?.currentA?.let { "%+.2f".format(it) },
      unit = "A",
      controls = controls,
      sub = { SubText(last?.powerW?.let { "%+.1f W".format(it) } ?: "-- W") },
  ) {
    TimeSeriesChart(
        times = points.map { it.tsMillis },
        segmentStarts = points.map { it.segmentStart },
        series = listOf(ChartSeries(points.map { it.currentA }, MaterialTheme.colorScheme.primary)),
        axis = axis,
        minSpan = 0.8f, // メーターレンジ -20〜20A の2%
        valueLabel = { "%.1f".format(it) },
        zeroLine = true,
    )
  }
}

@Composable
private fun VoltageCard(points: List<BatteryHistoryPoint>, axis: TimeAxis, controls: CardControls) {
  val main = points.lastOrNull { it.main != null }?.main
  val sub = points.lastOrNull { it.sub != null }?.sub
  val mainColor = MaterialTheme.colorScheme.primary
  val subColor = MaterialTheme.colorScheme.onSurface
  HistoryCard(
      label = "電圧 main",
      value = main?.let { "%.3f".format(it) },
      unit = "V",
      controls = controls,
      sub = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
          Legend("main", mainColor, dashed = false)
          Legend("sub ${sub?.let { "%.3f V".format(it) } ?: "--"}", subColor, dashed = true)
        }
      },
  ) {
    TimeSeriesChart(
        times = points.map { it.tsMillis },
        segmentStarts = points.map { it.segmentStart },
        series = listOf(
            ChartSeries(points.map { it.main }, mainColor),
            // 色だけで区別させない（色覚によっては見分けにくい）ため、sub は破線にする
            ChartSeries(points.map { it.sub }, subColor, dashed = true),
        ),
        axis = axis,
        minSpan = 0.08f, // メーターレンジ 11〜15V の2%
        valueLabel = { "%.1f".format(it) },
    )
  }
}

@Composable
private fun Legend(text: String, color: Color, dashed: Boolean) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    androidx.compose.foundation.Canvas(modifier = Modifier.size(width = 18.dp, height = 8.dp)) {
      drawLine(
          color = color,
          start = androidx.compose.ui.geometry.Offset(0f, size.height / 2),
          end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2),
          strokeWidth = 2.dp.toPx(),
          pathEffect = if (dashed) {
            androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
          } else {
            null
          },
      )
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp),
    )
  }
}

@Composable
private fun TempCard(points: List<BatteryHistoryPoint>, axis: TimeAxis, controls: CardControls) {
  val last = points.lastOrNull { it.temp != null }?.temp
  HistoryCard(label = "基板温度", value = last?.let { "%.1f".format(it) }, unit = "°C", controls = controls) {
    TimeSeriesChart(
        times = points.map { it.tsMillis },
        segmentStarts = points.map { it.segmentStart },
        series = listOf(ChartSeries(points.map { it.temp }, MaterialTheme.colorScheme.primary)),
        axis = axis,
        minSpan = 1f,
        valueLabel = { "%.0f".format(it) },
    )
  }
}
