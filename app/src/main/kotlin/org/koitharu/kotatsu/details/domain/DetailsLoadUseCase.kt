package org.koitharu.kotatsu.details.domain

import android.text.Html
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.text.getSpans
import androidx.core.text.parseAsHtml
import coil3.request.CachePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.select
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.MangaIntent
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.parser.CachingMangaRepository
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.ui.model.MangaOverride
import org.koitharu.kotatsu.core.util.ext.sanitize
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.explore.domain.RecoverMangaUseCase
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.parsers.util.recoverNotNull
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

class DetailsLoadUseCase @Inject constructor(
    private val mangaDataRepository: MangaDataRepository,
    private val localMangaRepository: LocalMangaRepository,
    private val localIndex: LocalMangaIndex,
    private val mangaRepositoryFactory: MangaRepository.Factory,
    private val recoverUseCase: RecoverMangaUseCase,
    private val imageGetter: Html.ImageGetter,
    private val networkState: NetworkState,
) {

    operator fun invoke(
        intent: MangaIntent,
        force: Boolean,
        onlineOnly: Boolean = false,
        readerChapter: (suspend (Manga) -> Long?)? = null,
    ): Flow<MangaDetails> = flow {
        val manga = requireNotNull(mangaDataRepository.resolveIntent(intent, withChapters = true)) {
            "Cannot resolve intent $intent"
        }
        val override = mangaDataRepository.getOverride(manga.id)
        if (org.koitharu.kotatsu.core.network.OfflineMode.enabled) {
            val local = if (manga.isLocal) localMangaRepository.getDetails(manga)
                else localMangaRepository.findSavedManga(manga, withDetails = true)?.manga
            if (local == null) throw java.io.IOException("No downloaded chapters available in offline mode")
            emit(MangaDetails(local, null, override, local.description, true))
            return@flow
        }
        if (onlineOnly) {
            val remote = if (manga.isLocal) requireNotNull(localMangaRepository.getRemoteManga(manga)) else manga
            val fresh = getDetails(remote.copy(chapters = null), force = true).getOrThrow()
            emit(MangaDetails(fresh, null, override, fresh.description?.parseAsHtml(withImages = false), true))
            return@flow
        }
        // The reader commits to the first usable chapter list. Merge the archive before
        // emitting cached web chapters, even when the source is reachable.
        if (!force && manga.isLocal && readerChapter != null) {
            val local = localMangaRepository.getDetails(manga)
            emit(MangaDetails(local, null, override, local.description, true))
            return@flow
        }
        if (!force && !manga.isLocal) {
            val offline = networkState.isOfflineOrRestricted()
            val gallery = manga.source.name == "ny_nhentai_net_all"
            val saved = when {
                offline -> localMangaRepository.findSavedManga(manga, withDetails = true)
                readerChapter != null || gallery -> localIndex.get(manga.id, withDetails = true)
                else -> null
            }
            if (!saved?.manga?.chapters.isNullOrEmpty()) {
                val details = MangaDetails(manga, saved, override, manga.description?.parseAsHtml(withImages = false), true)
                val requested = readerChapter?.invoke(details.toManga())
                if (offline || (gallery && readerChapter == null) ||
                    saved?.manga?.chapters?.any { it.id == requested } == true
                ) {
                    emit(details)
                    return@flow
                }
            }
        }
        emit(
            MangaDetails(
                manga = manga,
                localManga = null,
                override = override,
                description = manga.description?.parseAsHtml(withImages = false),
                isLoaded = false,
            ),
        )
        if (!force && !manga.isLocal && !manga.chapters.isNullOrEmpty()) {
            // The cached chapter list is already on screen. Don't start a request for a
            // title the user immediately leaves, or refresh in parallel with the reader.
            if (networkState.isOfflineOrRestricted()) return@flow
            if (readerChapter != null && readerChapter(manga) != null &&
                manga.source.name == "ny_nhentai_net_all" && manga.chapters.orEmpty().none { it.source.isLocal }
            ) return@flow
            if (readerChapter == null) delay(350)
        }
        if (manga.isLocal) {
            loadLocal(manga, override, force)
        } else {
            // Render the stored list right away, then bypass the details cache on title opens.
            loadRemote(manga, override, force || (readerChapter == null && !networkState.isOfflineOrRestricted()))
        }
    }.distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    /**
     * Load local manga + try to load the linked remote one if network is not restricted
     * Suppress any network errors
     */
    private suspend fun FlowCollector<MangaDetails>.loadLocal(manga: Manga, override: MangaOverride?, force: Boolean) {
        val skipNetworkLoad = !force && networkState.isOfflineOrRestricted()
        val localDetails = localMangaRepository.getDetails(manga)
        emit(
            MangaDetails(
                manga = localDetails,
                localManga = null,
                override = override,
                description = localDetails.description?.parseAsHtml(withImages = false),
                isLoaded = skipNetworkLoad,
            ),
        )
        if (skipNetworkLoad) {
            return
        }
        val remoteManga = localMangaRepository.getRemoteManga(manga)
        if (remoteManga == null) {
            emit(
                MangaDetails(
                    manga = localDetails,
                    localManga = null,
                    override = override,
                    description = localDetails.description?.parseAsHtml(withImages = true),
                    isLoaded = true,
                ),
            )
        } else {
            val remoteDetails = getDetails(remoteManga, force).getOrNull()
            val mangaDetails = MangaDetails(
                manga = remoteDetails ?: remoteManga,
                localManga = LocalManga(localDetails),
                override = override,
                description = (remoteDetails ?: localDetails).description?.parseAsHtml(withImages = true),
                isLoaded = true,
            )
            emit(mangaDetails)
            if (remoteDetails != null) {
                mangaDataRepository.updateChapters(mangaDetails.toManga())
                mangaDataRepository.updateCover(remoteDetails)
            }
        }
    }

    /**
     * Load remote manga + saved one if available
     * Throw network errors after loading local manga only
     */
    private suspend fun FlowCollector<MangaDetails>.loadRemote(
        manga: Manga,
        override: MangaOverride?,
        force: Boolean
    ) = coroutineScope {
        val remoteDeferred = async {
            getDetails(if (force) manga.copy(chapters = null) else manga, force)
        }
        val localDeferred = async(Dispatchers.IO) {
            localMangaRepository.findSavedManga(manga, withDetails = true)
        }
        // A full download-directory scan can outlast a cached or fast source response.
        // Show the chapters as soon as possible, but still merge local copies before saving.
        val earlyRemote = select<Manga?> {
            localDeferred.onAwait { null }
            remoteDeferred.onAwait { it.getOrNull() }
        }
        if (earlyRemote != null) {
            emit(MangaDetails(
                manga = earlyRemote,
                localManga = null,
                override = override,
                description = earlyRemote.description?.parseAsHtml(withImages = false),
                isLoaded = false,
            ))
        }
        val localManga = localDeferred.await()
        if (localManga != null && earlyRemote == null) {
            emit(
                MangaDetails(
                    manga = manga,
                    localManga = localManga,
                    override = override,
                    description = localManga.manga.description?.parseAsHtml(withImages = false),
                    isLoaded = false,
                ),
            )
        }
        val remoteDetails = remoteDeferred.await().getOrThrow()
        val html = remoteDetails.description ?: localManga?.manga?.description
        val hasImages = html?.contains("<img", ignoreCase = true) == true
        val mangaDetails = MangaDetails(
            manga = remoteDetails,
            localManga = localManga,
            override = override,
            description = html?.parseAsHtml(withImages = !hasImages),
            isLoaded = true,
        )
        emit(mangaDetails)
        mangaDataRepository.updateChapters(mangaDetails.toManga())
        mangaDataRepository.updateCover(remoteDetails)
        // The HTML image getter does blocking network reads. Never hold chapters behind it.
        if (hasImages) {
            emit(mangaDetails.copy(description = html?.parseAsHtml(withImages = true)))
        }
    }

    private suspend fun getDetails(seed: Manga, force: Boolean) = runCatchingCancellable {
        val repository = mangaRepositoryFactory.create(seed.source)
        if (repository is CachingMangaRepository) {
            repository.getDetails(seed, if (force) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
        } else {
            repository.getDetails(seed)
        }
    }.recoverNotNull { e ->
        if (e is NotFoundException) {
            recoverUseCase(seed)
        } else {
            null
        }
    }

    private suspend fun String.parseAsHtml(withImages: Boolean): CharSequence? = if (withImages) {
        runInterruptible(Dispatchers.IO) {
            parseAsHtml(imageGetter = imageGetter)
        }.filterSpans()
    } else {
        runInterruptible(Dispatchers.Default) {
            parseAsHtml()
        }.filterSpans().sanitize()
    }.trim().nullIfEmpty()

    private fun Spanned.filterSpans(): Spanned {
        val spannable = SpannableString.valueOf(this)
        val spans = spannable.getSpans<ForegroundColorSpan>()
        for (span in spans) {
            spannable.removeSpan(span)
        }
        return spannable
    }
}
