package info.karuru.cariot.upload

import info.karuru.cariot.db.ServiceRuntimeSegment
import info.karuru.cariot.db.ServiceRuntimeSegmentDao
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadRuntimeRecorderTest {
  private class FakeDao : ServiceRuntimeSegmentDao {
    val rows = mutableListOf<ServiceRuntimeSegment>()

    override suspend fun insert(segment: ServiceRuntimeSegment): Long {
      rows += segment.copy(id = rows.size.toLong())
      return rows.last().id
    }

    // Roomの実DAOと同じく、キャンセル済みのコルーチンからの呼び出しは書き込まずに失敗させる
    override suspend fun close(id: Long, endTs: Long) {
      yield()
      rows[id.toInt()] = rows[id.toInt()].copy(endTs = endTs)
    }

    override suspend fun closeOrphans(kind: String) = Unit
    override suspend fun segmentsOverlapping(kind: String, windowStart: Long) = rows.toList()
    override suspend fun deleteOlderThan(windowStart: Long) = Unit
  }

  private val dao = FakeDao()
  private var now = 1000L
  private val recorder = UploadRuntimeRecorder(dao) { now }

  @Test
  fun `正常終了で終了時刻が確定する`() = runBlocking {
    recorder.record { now = 1500 }
    assertEquals(1500L, dao.rows.single().endTs)
  }

  @Test
  fun `実行中もendTsはnullにならずtouchで進む`() = runBlocking {
    recorder.record { touch ->
      assertEquals(1000L, dao.rows.single().endTs)
      now = 1200
      touch()
      assertEquals(1200L, dao.rows.single().endTs)
    }
  }

  @Test
  fun `途中でキャンセルされても終了時刻が確定する`() = runBlocking {
    val started = CompletableDeferred<Unit>()
    val job = launch {
      recorder.record {
        started.complete(Unit)
        awaitCancellation()
      }
    }
    started.await()
    now = 1800
    job.cancelAndJoin()
    assertEquals(1800L, dao.rows.single().endTs)
  }

  @Test
  fun `例外で抜けても終了時刻が確定する`() = runBlocking {
    runCatching {
      recorder.record {
        now = 1300
        error("送信中の例外")
      }
    }
    assertEquals(1300L, dao.rows.single().endTs)
  }
}
