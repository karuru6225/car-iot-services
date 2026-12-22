package info.karuru.cariot.history

import android.util.Log
import info.karuru.cariot.AppConfig
import info.karuru.cariot.auth.AccessTokenResult
import info.karuru.cariot.auth.AuthStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

private const val TAG = "BatteryHistoryClient"
private const val POLL_INTERVAL_MS = 1_500L

// Athenaのクエリは通常数秒、30日分でも十数秒で終わる。待ちすぎると画面が固まって
// 見えるため、45秒で打ち切って失敗として表示する。
private const val MAX_POLLS = 30

sealed interface FetchResult {
  data class Ok(val samples: List<BatterySample>) : FetchResult
  data object AuthRequired : FetchResult
  data class Failed(val message: String) : FetchResult
}

// GET /data（infra/lambda_src/query/index.py）の非同期ポーリングAPIを叩く。
// クエリ投入 → execution_id → SUCCEEDEDまでポーリング、というWeb管理画面と同じ流れ。
class BatteryHistoryClient(private val authStore: AuthStore) {
  private val client = OkHttpClient.Builder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .build()

  private val isoFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

  suspend fun fetch(start: Instant, end: Instant, thingPrefix: String): FetchResult {
    val startUrl = "${AppConfig.API_ENDPOINT}/data".toHttpUrl().newBuilder()
        .addQueryParameter("type", "battery")
        .addQueryParameter("start_time", isoFormat.format(start))
        .addQueryParameter("end_time", isoFormat.format(end))
        .build()
        .toString()

    val started = get(startUrl)
    if (started !is HttpOutcome.Body) return started.toFailure()
    val executionId = BatteryHistory.parseExecutionId(started.body)
        ?: return FetchResult.Failed("クエリを開始できませんでした")

    val pollUrl = "${AppConfig.API_ENDPOINT}/data".toHttpUrl().newBuilder()
        .addQueryParameter("execution_id", executionId)
        .build()
        .toString()
    repeat(MAX_POLLS) {
      delay(POLL_INTERVAL_MS)
      val polled = get(pollUrl)
      if (polled !is HttpOutcome.Body) return polled.toFailure()
      when (BatteryHistory.parseQueryState(polled.body)) {
        QueryState.RUNNING -> Unit
        QueryState.SUCCEEDED -> return FetchResult.Ok(BatteryHistory.parseRows(polled.body, thingPrefix))
        QueryState.FAILED -> {
          Log.w(TAG, "クエリ失敗: ${polled.body.take(300)}")
          return FetchResult.Failed("サーバー側のクエリが失敗しました")
        }
      }
    }
    return FetchResult.Failed("時間内に結果が返りませんでした")
  }

  private sealed interface HttpOutcome {
    data class Body(val body: String) : HttpOutcome
    data object Unauthorized : HttpOutcome
    data class Error(val message: String) : HttpOutcome
  }

  private fun HttpOutcome.toFailure(): FetchResult = when (this) {
    is HttpOutcome.Body -> FetchResult.Failed("想定外の応答")
    HttpOutcome.Unauthorized -> FetchResult.AuthRequired
    is HttpOutcome.Error -> FetchResult.Failed(message)
  }

  private suspend fun get(url: String): HttpOutcome {
    val token = when (val t = authStore.getValidAccessToken()) {
      is AccessTokenResult.Valid -> t.token
      AccessTokenResult.SessionExpired -> return HttpOutcome.Unauthorized
      AccessTokenResult.Unavailable -> return HttpOutcome.Error("トークンを取得できません（通信エラー）")
    }
    val request = Request.Builder()
        .url(url)
        .addHeader("Authorization", "Bearer $token")
        .get()
        .build()
    return withContext(Dispatchers.IO) {
      try {
        client.newCall(request).execute().use { res ->
          when {
            res.code == 401 -> HttpOutcome.Unauthorized
            res.code !in 200..299 -> HttpOutcome.Error("サーバーエラー (${res.code})")
            else -> HttpOutcome.Body(res.body.string())
          }
        }
      } catch (e: IOException) {
        Log.w(TAG, "通信エラー: ${e.message}")
        HttpOutcome.Error("通信できません")
      }
    }
  }
}
