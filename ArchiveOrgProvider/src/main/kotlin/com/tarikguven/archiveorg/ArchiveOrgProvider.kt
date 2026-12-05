package com.tarikguven.archiveorg

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.toNewSearchResponseList
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.StringUtils.encodeUri
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import kotlin.math.roundToInt

/**
 * Archive.org (Internet Archive) üzerindeki ücretsiz ve yasal video
 * koleksiyonlarını gösterir: feature_films, classic_tv, anime, short_films.
 *
 * Kaynaklar:
 *  - Arama/listeleme: https://archive.org/advancedsearch.php
 *  - Detay/metaveri:  https://archive.org/metadata/{identifier}
 *  - Oynatma:         https://archive.org/download/{identifier}/{dosya}
 */
class ArchiveOrgProvider : MainAPI() {
    override var mainUrl = "https://archive.org"
    override var name = "Archive.org (Yasal)"
    override var lang = "tr"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)
    override val hasMainPage = true

    private val mapper by lazy {
        jacksonObjectMapper().apply {
            configure(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, true)
            configure(DeserializationFeature.ACCEPT_EMPTY_ARRAY_AS_NULL_OBJECT, true)
            configure(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT, true)
            configure(DeserializationFeature.ACCEPT_FLOAT_AS_INT, true)
            configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        }
    }

    /** Ana sayfa satırları: (başlık, archive.org koleksiyon adı) */
    private val homeRows = listOf(
        "Öne Çıkan Filmler" to "feature_films",
        "Klasik Diziler" to "classic_tv",
        "Animeler" to "anime",
        "Kısa Filmler" to "short_films",
    )

    /** Jackson ile güvenli çözümleme; hata durumunda null döner. */
    private inline fun <reified T> parseJson(text: String): T? = try {
        mapper.readValue(text)
    } catch (e: Exception) {
        logError(e)
        null
    }

    // ------------------------------------------------------------------
    // Ana sayfa / arama
    // ------------------------------------------------------------------

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        // Satırları paralel çek; bir satırın hatası diğerini etkilemesin.
        val lists = coroutineScope {
            homeRows.map { (label, collection) ->
                async {
                    try {
                        val docs = fetchDocs("collection:($collection)", page)
                        val items = docs.mapNotNull { it.toSearchResponse() }
                        if (items.isEmpty()) null
                        else HomePageList(label, items, true)
                    } catch (e: Exception) {
                        logError(e)
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        return newHomePageResponse(lists)
    }

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        return try {
            val docs = fetchDocs("${query.encodeUri()}+mediatype:(movies OR tvshow OR television)", page)
            docs.mapNotNull { it.toSearchResponse() }.toNewSearchResponseList()
        } catch (e: Exception) {
            logError(e)
            null
        }
    }

    /** advancedsearch.php çağrısı. [encodedQ] URL-encode edilmiş sorgu parçası olmalı. */
    private suspend fun fetchDocs(encodedQ: String, page: Int): List<SearchDoc> {
        val url = "$mainUrl/advancedsearch.php?q=$encodedQ" +
            "&fl[]=identifier&fl[]=title&fl[]=mediatype&rows=26&page=$page&output=json"
        val text = app.get(url).text
        return parseJson<SearchRoot>(text)?.response?.docs ?: emptyList()
    }

    private fun SearchDoc.toSearchResponse(): SearchResponse? {
        val id = identifier ?: return null
        val title = title?.firstOrNull() ?: id
        return newMovieSearchResponse(title, "$mainUrl/details/$id", TvType.Movie) {
            posterUrl = "$mainUrl/services/img/$id"
        }
    }

    // ------------------------------------------------------------------
    // Detay (load)
    // ------------------------------------------------------------------

    override suspend fun load(url: String): LoadResponse {
        val identifier = url.substringAfterLast("/")
        val text = app.get("$mainUrl/metadata/$identifier").text
        val meta = parseJson<MetadataRoot>(text)
            ?: throw ErrorLoadingException("Archive.org metaverisi okunamadı: $identifier")
        return meta.toLoadResponse(identifier)
    }

    private suspend fun MetadataRoot.toLoadResponse(fallbackId: String): LoadResponse {
        val entry = metadata
        val identifier = entry?.identifier ?: fallbackId
        val title = entry?.title?.firstOrNull() ?: identifier
        val playable = files.orEmpty().filter { it.isPlayable() }
        val poster = "$mainUrl/services/img/$identifier"
        val plotText = entry?.description?.joinToString("\n")?.let { cleanHtml(it) }
        val tagNames = entry?.subject
            ?.flatMap { it.split(";") }
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
        val actorList = entry?.creator?.map { ActorData(Actor(it), roleString = "Creator") }
        val yearNum = extractYear(entry?.year ?: entry?.date)

        return if (playable.map { it.uniqueName() }.distinct().size <= 1) {
            // Tek benzersiz video → film
            val best = playable.maxByOrNull { it.sizeBytes() }
            newMovieLoadResponse(
                title,
                "$mainUrl/details/$identifier",
                TvType.Movie,
                identifier
            ) {
                plot = plotText
                year = yearNum
                tags = tagNames
                posterUrl = poster
                duration = ((best?.lengthSeconds() ?: 0f) / 60).roundToInt()
                actors = actorList
            }
        } else {
            // Birden fazla benzersiz video → dizi / bölüm listesi
            val episodes = playable
                .groupBy { it.uniqueName() }
                .map { (_, group) ->
                    val main = group.maxByOrNull { it.sizeBytes() } ?: group.first()
                    val episodeInfo = extractEpisode(main.original ?: main.name ?: "")
                    val thumbFile = files.orEmpty().firstOrNull {
                        it.format.equals("Thumbnail", true) &&
                            (it.original == main.original || it.original == main.name)
                    }
                    val thumbUrl = thumbFile?.name?.let {
                        "$mainUrl/download/$identifier/${it.encodeUri()}"
                    }
                    newEpisode(EpisodeRef(identifier, main.name).toJson()) {
                        name = main.displayTitle()
                        season = episodeInfo.first
                        episode = episodeInfo.second
                        runTime = (main.lengthSeconds() / 60).roundToInt()
                        posterUrl = thumbUrl ?: poster
                    }
                }
                .sortedWith(compareBy({ it.season }, { it.episode }))

            newTvSeriesLoadResponse(
                title,
                "$mainUrl/details/$identifier",
                TvType.TvSeries,
                episodes
            ) {
                plot = plotText
                year = yearNum
                tags = tagNames
                posterUrl = poster
            }
        }
    }

    // ------------------------------------------------------------------
    // Oynatma (loadLinks)
    // ------------------------------------------------------------------

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // Film: data doğrudan identifier; bölüm: EpisodeRef JSON'u
        val ref = parseJson<EpisodeRef>(data) ?: EpisodeRef(data, null)
        val text = app.get("$mainUrl/metadata/${ref.id}").text
        val meta = parseJson<MetadataRoot>(text) ?: return false
        val playable = meta.files.orEmpty().filter { it.isPlayable() }

        val target = ref.file
            ?.let { fname -> playable.find { it.name == fname } }
            ?: playable.maxByOrNull { it.sizeBytes() }
            ?: return false

        val fileName = target.name ?: return false
        val videoUrl = "$mainUrl/download/${ref.id}/${fileName.encodeUri()}"
        callback(
            newExtractorLink(name, target.displayTitle(), videoUrl) {
                quality = qualityFor(target.height)
                referer = ""
            }
        )

        // Altyazılar (aynı temel ada sahip altyazı dosyaları)
        val base = target.uniqueName()
        for (sub in meta.files.orEmpty()) {
            if (!sub.isSubtitle()) continue
            if (!sub.uniqueName().equals(base, ignoreCase = true)) continue
            val subName = sub.name ?: continue
            subtitleCallback(
                newSubtitleFile(
                    sub.languageFromName(),
                    "$mainUrl/download/${ref.id}/${subName.encodeUri()}"
                )
            )
        }
        return true
    }

    // ------------------------------------------------------------------
    // Veri modelleri
    // ------------------------------------------------------------------

    private data class SearchRoot(val response: SearchBody?)
    private data class SearchBody(val docs: List<SearchDoc>?)

    private data class SearchDoc(
        val identifier: String?,
        val mediatype: String?,
        val title: List<String>?
    )

    private data class EpisodeRef(val id: String, val file: String?)

    private data class MetadataRoot(val metadata: MetadataEntry?, val files: List<MediaFile>?)

    private data class MetadataEntry(
        val identifier: String?,
        val title: List<String>?,
        val description: List<String>?,
        val subject: List<String>?,
        val creator: List<String>?,
        val date: String?,
        val year: String?
    )

    private data class MediaFile(
        val name: String?,
        val format: String?,
        val title: List<String>?,
        val original: String?,
        val length: String?,
        val size: Float?,
        val height: Int?
    ) {
        fun displayTitle(): String = title?.firstOrNull()
            ?: original?.substringAfterLast('/')?.substringBeforeLast('.')
            ?: name?.substringBeforeLast('.')
            ?: "Video"

        /** Kalite/sürüm eklerini atıp benzersiz bölüm adı üretir. */
        fun uniqueName(): String {
            val raw = (title?.firstOrNull() ?: original ?: name ?: "").substringAfterLast('/')
            val cleaned = raw
                .substringBeforeLast('.')
                .replace('_', ' ')
                .replace(qualityTokenRegex, " ")
                .replace(whitespaceRegex, " ")
                .trim()
                .lowercase()
            return cleaned.ifBlank { raw.lowercase() }
        }

        fun lengthSeconds(): Float {
            val l = length ?: return 0f
            l.toFloatOrNull()?.let { return it }
            if (!l.contains(':')) return 0f
            val parts = l.split(':')
            fun part(i: Int): Float = parts.getOrNull(i)?.toFloatOrNull() ?: 0f
            return when (parts.size) {
                2 -> (part(0) * 60f) + part(1)
                3 -> (part(0) * 3600f) + (part(1) * 60f) + part(2)
                else -> 0f
            }
        }

        fun sizeBytes(): Float = size ?: 0f

        fun isPlayable(): Boolean {
            val n = name ?: return false
            if (n.startsWith("Thumbs", true)) return false
            val f = format?.lowercase() ?: return false
            val videoFormat = f.contains("mpeg") || f.contains("h.264") ||
                f.contains("matroska") || f.contains("divx") ||
                f.contains("ogg") || f.contains("webm")
            return videoFormat && lengthSeconds() >= 10f
        }

        fun isSubtitle(): Boolean {
            val n = name?.lowercase() ?: return false
            val f = format?.lowercase() ?: ""
            return n.endsWith(".srt") || n.endsWith(".vtt") ||
                n.endsWith(".ass") || n.endsWith(".ssa") ||
                f.contains("subrip") || f.contains("substation") || f == "vtt"
        }

        fun languageFromName(): String {
            val n = (name ?: "").lowercase()
            return when {
                "turk" in n -> "tr"
                "german" in n -> "de"
                "french" in n -> "fr"
                "spanish" in n -> "es"
                "arabic" in n -> "ar"
                else -> "en"
            }
        }
    }

    companion object {
        private val qualityTokenRegex = Regex(
            "(?i)\\b(\\d{3,4}p|x26[45]|hevc|h\\.?26[45]|bluray|web-?rip|web-?dl|" +
                "hdtv|hdrip|brrip|dvdrip|512kb|aac|ac3|remux|full hd)\\b|" +
                "\\b(480|720|1080|2160)\\b"
        )
        private val whitespaceRegex = Regex("\\s+")
        private val yearRegex = Regex("\\b((?:19|20)\\d{2})\\b")

        private val seasonEpisodePatterns = listOf(
            Regex("S(\\d+)E(\\d+)", RegexOption.IGNORE_CASE),
            Regex("S(\\d+)\\s*E(\\d+)", RegexOption.IGNORE_CASE),
            Regex("Season\\s*(\\d+)\\D*Episode\\s*(\\d+)", RegexOption.IGNORE_CASE),
            Regex("Episode\\s*(\\d+)\\D*Season\\s*(\\d+)", RegexOption.IGNORE_CASE),
            Regex("Episode\\s*(\\d+)", RegexOption.IGNORE_CASE),
            Regex("Bolum\\s*(\\d+)", RegexOption.IGNORE_CASE),
        )

        fun extractEpisode(text: String): Pair<Int?, Int?> {
            for (pattern in seasonEpisodePatterns) {
                val m = pattern.find(text) ?: continue
                val g = m.groupValues
                return when (g.size) {
                    3 -> g[1].toIntOrNull() to g[2].toIntOrNull()
                    else -> null to g.getOrNull(1)?.toIntOrNull()
                }
            }
            return null to null
        }

        fun extractYear(date: String?): Int? =
            date?.let { yearRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() }

        fun qualityFor(height: Int?): Int = when {
            height == null -> Qualities.Unknown.value
            height >= 2160 -> Qualities.P2160.value
            height >= 1440 -> Qualities.P1440.value
            height >= 1080 -> Qualities.P1080.value
            height >= 720 -> Qualities.P720.value
            height >= 480 -> Qualities.P480.value
            height >= 360 -> Qualities.P360.value
            height >= 240 -> Qualities.P240.value
            else -> Qualities.P144.value
        }

        fun cleanHtml(html: String): String = Jsoup.parse(html).text()
    }
}
