package info.karuru.cariot.history

import info.karuru.cariot.auth.AuthStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

enum class HistoryRange(val label: String, val duration: Duration) {
  H24("24時間", Duration.ofHours(24)),
  D7("7日", Duration.ofDays(7)),
  // GET /data の上限は720時間（30日ちょうど）
  D30("30日", Duration.ofDays(30)),
}

data class HistoryState(
    val points: List<BatteryHistoryPoint>? = null,
    val fetchedAtMillis: Long? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val authRequired: Boolean = false,
)

// 期間ごとの取得結果をプロセス内に保持する。タブを行き来するたびにAthenaへ
// 問い合わせると費用が積み上がるため、自動では再取得しない（更新は手動のみ）。
object BatteryHistoryRepository {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private val _states = MutableStateFlow<Map<HistoryRange, HistoryState>>(emptyMap())
  val states: StateFlow<Map<HistoryRange, HistoryState>> = _states.asStateFlow()

  // まだ一度も取得していない期間だけ取りに行く（タブ表示時用）。
  fun loadIfAbsent(range: HistoryRange, bleName: String, authStore: AuthStore) {
    val s = _states.value[range]
    if (s?.points != null || s?.loading == true || s?.error != null) return
    refresh(range, bleName, authStore)
  }

  fun refresh(range: HistoryRange, bleName: String, authStore: AuthStore) {
    if (_states.value[range]?.loading == true) return
    val prefix = BatteryHistory.thingPrefixFor(bleName)
    if (prefix == null) {
      set(range) { it.copy(error = "ESP32に一度接続すると表示できます") }
      return
    }
    set(range) { it.copy(loading = true, error = null, authRequired = false) }
    scope.launch {
      val end = Instant.now()
      val result = BatteryHistoryClient(authStore).fetch(end.minus(range.duration), end, prefix)
      when (result) {
        is FetchResult.Ok -> {
          val points = BatteryHistory.derive(result.samples, BatteryHistory.gapThreshold(result.samples))
          set(range) { HistoryState(points = points, fetchedAtMillis = System.currentTimeMillis()) }
        }
        FetchResult.AuthRequired -> set(range) {
          it.copy(loading = false, error = "ログインすると表示できます（接続タブ）", authRequired = true)
        }
        // 失敗しても前回の結果は残す（古いグラフでも無いよりは役に立つ）
        is FetchResult.Failed -> set(range) { it.copy(loading = false, error = result.message) }
      }
    }
  }

  private fun set(range: HistoryRange, f: (HistoryState) -> HistoryState) {
    _states.update { m -> m + (range to f(m[range] ?: HistoryState())) }
  }
}
