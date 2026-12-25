package info.karuru.cariot.upload

import info.karuru.cariot.db.SERVICE_KIND_UPLOAD
import info.karuru.cariot.db.ServiceRuntimeSegment
import info.karuru.cariot.db.ServiceRuntimeSegmentDao
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// CarIotUploadServiceの稼働区間を記録する。endTs=nullの行を一切作らないのが要点。
// nullのまま中断されると、その行は「今も稼働中」と数えられ続けてdeleteOlderThan()でも消えず、
// 比率判定が自動アップロードを見送り続ける原因になる。
class UploadRuntimeRecorder(
    private val dao: ServiceRuntimeSegmentDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
  // blockの実行中を1つの稼働区間として記録する。blockはバッチを送るたびにtouch()を呼び、
  // endTsを進める。例外・キャンセルで抜けてもendTsを確定させ、プロセスごと強制終了された
  // 場合でも最後のtouch()までの稼働時間が残る。
  suspend fun <T> record(block: suspend (touch: suspend () -> Unit) -> T): T {
    val startTs = clock()
    val id = dao.insert(
        ServiceRuntimeSegment(kind = SERVICE_KIND_UPLOAD, startTs = startTs, endTs = startTs),
    )
    try {
      return block { dao.close(id, clock()) }
    } finally {
      withContext(NonCancellable) { dao.close(id, clock()) }
    }
  }
}
