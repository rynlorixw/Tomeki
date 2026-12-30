package org.koitharu.kotatsu.backups.data.model

import org.koitharu.kotatsu.core.db.ReadingDates
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity

@Serializable
class ScrobblingBackup(
	@SerialName("scrobbler") val scrobbler: Int,
	@SerialName("id") val id: Int,
	@SerialName("manga_id") val mangaId: Long,
	@SerialName("target_id") val targetId: Long,
	@SerialName("status") val status: String?,
	@SerialName("chapter") val chapter: Int,
	@SerialName("comment") val comment: String?,
	@SerialName("rating") val rating: Float,
    @SerialName("started_at") val started: String? = null,
    @SerialName("finished_at") val finished: String? = null,
    @SerialName("dates_only") val datesOnly: Boolean = false,
) {

	constructor(entity: ScrobblingEntity, dates: ReadingDates? = null) : this(
        started = dates?.started, finished = dates?.finished,
		scrobbler = entity.scrobbler,
		id = entity.id,
		mangaId = entity.mangaId,
		targetId = entity.targetId,
		status = entity.status,
		chapter = entity.chapter,
		comment = entity.comment,
		rating = entity.rating,
	)

	fun dates(): ReadingDates? {
        if (scrobbler != 0 || id != 0 || (started == null && finished == null)) return null
        val start = started?.takeIf { it.isNotBlank() }?.let { java.time.LocalDate.parse(it) }
        val end = finished?.takeIf { it.isNotBlank() }?.let { java.time.LocalDate.parse(it) }
        require(start == null || end == null || start <= end)
        return ReadingDates(mangaId, start?.toString(), end?.toString())
    }

    fun toEntity() = ScrobblingEntity(
		scrobbler = scrobbler,
		id = id,
		mangaId = mangaId,
		targetId = targetId,
		status = if (scrobbler == 0 && id == 0 && status.equals("re_reading", true)) "rereading" else status,
		chapter = chapter,
		comment = comment,
		rating = rating,
	)
}
