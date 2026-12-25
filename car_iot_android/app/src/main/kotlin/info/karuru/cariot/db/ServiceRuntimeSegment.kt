package info.karuru.cariot.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

const val SERVICE_KIND_FOREGROUND = "FOREGROUND"
const val SERVICE_KIND_UPLOAD = "UPLOAD"

// CarIotForegroundService/CarIotUploadServiceそれぞれの稼働区間（docs/car_iot_android_plan.md）。
// FOREGROUNDは開始時にendTs=nullでinsertし、正常終了時にendTsをUPDATEする。
// UPLOADはendTs=nullの行を作らない（理由はupload/UploadRuntimeRecorder.kt）。
@Entity(tableName = "service_runtime_segment")
data class ServiceRuntimeSegment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val startTs: Long,
    val endTs: Long?,
)

@Dao
interface ServiceRuntimeSegmentDao {
  @Insert
  suspend fun insert(segment: ServiceRuntimeSegment): Long

  @Query("UPDATE service_runtime_segment SET endTs = :endTs WHERE id = :id")
  suspend fun close(id: Long, endTs: Long)

  // 終了時刻が記録されないまま残った区間を長さ0で閉じる。実際の終了時刻は分からないが、
  // 「今も稼働中」と数え続けるより、数秒〜数十秒の稼働を数え落とす方が実害が小さい。
  @Query("UPDATE service_runtime_segment SET endTs = startTs WHERE kind = :kind AND endTs IS NULL")
  suspend fun closeOrphans(kind: String)

  // windowStartより前に完全に終了した区間は24時間ウィンドウの稼働時間計算に寄与しないため、
  // それ以外（実行中=endTs IS NULL、またはendTsがwindowStart以降）だけ取得すれば足りる。
  @Query(
      "SELECT * FROM service_runtime_segment WHERE kind = :kind " +
          "AND (endTs IS NULL OR endTs >= :windowStart)",
  )
  suspend fun segmentsOverlapping(kind: String, windowStart: Long): List<ServiceRuntimeSegment>

  // 集計に二度と使われない完全終了済みの古い区間を間引き、テーブル肥大化を防ぐ。
  @Query("DELETE FROM service_runtime_segment WHERE endTs IS NOT NULL AND endTs < :windowStart")
  suspend fun deleteOlderThan(windowStart: Long)
}
