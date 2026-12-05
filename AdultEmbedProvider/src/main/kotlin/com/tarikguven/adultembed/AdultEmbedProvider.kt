package com.tarikguven.adultembed

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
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
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.toNewSearchResponseList
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.StringUtils.encodeUri
import com.lagradost.cloudstream3.utils.getQualityFromName
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * AdultEmbed (+18) içerik sağlayıcısı.
 *
 * API uçları (anahtarsız, ücretsiz):
 *  - Listeleme:  GET /api/v1/search?q=...&page=N
 *  - Kategoriler: GET /api/v1/categories?page=1
 *  - Kategoriye göre: GET /api/database/browse/?categories={slug}&sort=-published_at&page=N
 *  - Detay:      GET /api/videos/{id}
 *
 * Oynatma zinciri (loadLinks):
 *  1. GET /player/embed/{id}/  -> sayfadan NONCE + PRIMARY_ID çekilir
 *  2. POST /player/resolve/{id}/  {"n": NONCE, "source_id": PRIMARY_ID}
 *     -> {"type": ..., "r": "/player/r/{token}/"}
 *  3. /player/r/{token}/ uç noktası yönlendirir:
 *     - Direct CDN video (mp4/m3u8) -> doğrudan bağlantı
 *     - DoodStream tarzı embed (playmogo.com) -> yerleşik extractor ile çözülür
 *
 * NOT: Nonce IP'ye bağlıdır ve ~90 sn geçerlidir; 403/boş yanıtta
 * player sayfası bir kez daha çekilerek yenilenir.
 */
class AdultEmbedProvider : MainAPI() {
    override var mainUrl = "https://adultembed.com"
    override var name = "AdultEmbed (+18)"
    override var lang = "tr"
    override val supportedTypes = setOf(TvType.NSFW)
    override val hasMainPage = true

    private val mapper by lazy {
        jacksonObjectMapper().apply {
            configure(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, true)
            configure(DeserializationFeature.ACCEPT_EMPTY_ARRAY_AS_NULL_OBJECT, true)
            configure(DeserializationFeature.ACCEPT_FLOAT_AS_INT, true)
            configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        }
    }

    private inline fun <reified T> parseJson(text: String): T? = try {
        mapper.readValue(text)
    } catch (e: Exception) {
        logError(e)
        null
    }

    private val browserHeaders: Map<String, String>
        get() = mapOf("User-Agent" to USER_AGENT)

    // ------------------------------------------------------------------
    // Ana sayfa / arama
    // ------------------------------------------------------------------

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val categories = try {
            val text = app.get("$mainUrl/api/v1/categories?page=1", headers = browserHeaders).text
            parseJson<CategoriesRoot>(text)?.results ?: emptyList()
        } catch (e: Exception) {
            logError(e)
            emptyList()
        }

        // (satır başlığı, kategori slug) — null slug = "Yeni Eklenenler"
        val rows: List<Pair<String, String?>> = buildList {
            add("Yeni Eklenenler" to null)
            categories.take(8).forEach { cat ->
                val slug = cat.slug ?: return@forEach
                add((cat.name ?: slug) to slug)
            }
        }

        val lists = coroutineScope {
            rows.map { (label, slug) ->
                async { fetchRow(label, slug, page) }
            }.awaitAll().filterNotNull()
        }
        return newHomePageResponse(lists)
    }

    private suspend fun fetchRow(label: String, categorySlug: String?, page: Int): HomePageList? {
        if (label.isBlank()) return null
        return try {
            val url = buildString {
                append("$mainUrl/api/database/browse/?sort=-published_at&page_size=24&page=$page")
                categorySlug?.let { append("&categories=${it.encodeUri()}") }
            }
            val text = app.get(url, headers = browserHeaders).text
            val items = parseJson<BrowseRoot>(text)?.results
                ?.mapNotNull { it.toSearchResponse() }
                ?: emptyList()
            if (items.isEmpty()) null else HomePageList(label, items, true)
        } catch (e: Exception) {
            logError(e)
            null
        }
    }

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        return try {
            val url = "$mainUrl/api/v1/search?q=${query.encodeUri()}&page=$page"
            val text = app.get(url, headers = browserHeaders).text
            val items = parseJson<SearchRoot>(text)?.results
                ?.mapNotNull { it.toSearchResponse() }
                ?: return null
            items.toNewSearchResponseList()
        } catch (e: Exception) {
            logError(e)
            null
        }
    }

    private fun AEVideo.toSearchResponse(): SearchResponse? {
        val vid = id ?: return null
        return newMovieSearchResponse(title ?: "Video $vid", "$mainUrl/video/$vid", TvType.NSFW) {
            posterUrl = thumbnail
        }
    }

    // ------------------------------------------------------------------
    // Detay (load)
    // ------------------------------------------------------------------

    override suspend fun load(url: String): LoadResponse {
        val id = url.substringAfterLast("/")
        val text = app.get("$mainUrl/api/videos/$id", headers = browserHeaders).text
        val detail = parseJson<AEVideo>(text)
            ?: throw ErrorLoadingException("Video bilgisi okunamadı: $id")

        val title = detail.title ?: id
        return newMovieLoadResponse(title, url, TvType.NSFW, id) {
            plot = detail.description
            posterUrl = detail.thumbnail
            duration = (detail.duration_seconds ?: 0) / 60
            year = detail.published_at?.take(4)?.toIntOrNull()
            tags = detail.categories?.mapNotNull { it.name }.orEmpty() +
                detail.performers?.mapNotNull { it.name }.orEmpty()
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
        val videoId = data
        val embedUrl = "$mainUrl/player/embed/$videoId/"
        val headers = mapOf("User-Agent" to USER_AGENT, "Referer" to embedUrl)

        // En fazla 2 deneme: nonce 90 sn'de bir yenilenir
        repeat(2) {
            // 1) Player sayfasından nonce ve kaynak id
            val html = app.get(embedUrl, headers = headers).text
            val nonce = nonceRegex.find(html)?.groupValues?.get(1) ?: return false
            val sourceId = sourceIdRegex.find(html)?.groupValues?.get(1)?.toLongOrNull()
                ?: return false

            // 2) Resolve
            val resp = app.post(
                "$mainUrl/player/resolve/$videoId/",
                headers = headers,
                json = mapOf("n" to nonce, "source_id" to sourceId)
            )
            val r = if (resp.code == 200) {
                parseJson<ResolveRoot>(resp.text)?.r
            } else null

            // nonce süresi dolmuş olabilir → bir sonraki denemede yenilenir
            if (r.isNullOrBlank()) return@repeat

            // 3) Yönlendirme zinciri (gövdeyi indirmeden)
            val start = if (r.startsWith("http")) r else mainUrl + r
            val (finalUrl, isMedia) = followRedirects(start, headers) ?: return false

            if (isMedia) {
                callback(
                    newExtractorLink(name, name, finalUrl) {
                        quality = getQualityFromName(finalUrl)
                        referer = "$mainUrl/"
                    }
                )
            } else {
                // DoodStream tarzı embed (ör. playmogo.com) — yerleşik extractor çözer
                loadExtractor(finalUrl, embedUrl, subtitleCallback, callback)
            }
            return true
        }
        return false
    }

    /**
     * allowRedirects=false ile zinciri adım adım takip eder.
     * Dönen ikili: (son URL, doğrudan medya mı?).
     * Medya gövdesi asla okunmaz; sadece başlıklarına bakılır.
     */
    private suspend fun followRedirects(
        start: String,
        headers: Map<String, String>
    ): Pair<String, Boolean>? {
        var current = start
        repeat(8) {
            if (looksLikeMedia(current)) return current to true

            val resp = app.get(current, headers = headers, allowRedirects = false)
            when {
                resp.code in 301..308 -> {
                    val loc = resp.headers["Location"] ?: return null
                    current = resolveLocation(loc, current) ?: return null
                }

                resp.code == 200 -> {
                    val ct = resp.headers["Content-Type"] ?: ""
                    val media = ct.contains("video") || ct.contains("audio") ||
                        ct.contains("octet-stream")
                    try {
                        resp.okhttpResponse.close()
                    } catch (_: Exception) {
                    }
                    return current to media
                }

                else -> return null
            }
        }
        return null
    }

    private fun resolveLocation(loc: String, base: String): String? = try {
        when {
            loc.startsWith("http://") || loc.startsWith("https://") -> loc
            else -> java.net.URI(base).resolve(loc).toString()
        }
    } catch (e: Exception) {
        if (loc.startsWith("/")) mainUrl + loc else null
    }

    private fun looksLikeMedia(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".mp4") ||
            path.endsWith(".mkv") || path.endsWith(".webm") ||
            path.endsWith(".ts") || path.endsWith(".mpd")
    }

    // ------------------------------------------------------------------
    // Veri modelleri
    // ------------------------------------------------------------------

    private data class SearchRoot(val results: List<AEVideo>?)
    private data class BrowseRoot(val results: List<AEVideo>?)
    private data class CategoriesRoot(val results: List<AECategory>?)
    private data class ResolveRoot(val type: String?, val t: String?, val r: String?)

    private data class AECategory(val name: String?, val slug: String?)

    private data class AEVideo(
        val id: Long?,
        val title: String?,
        val description: String?,
        val duration_seconds: Int?,
        val thumbnail: String?,
        val published_at: String?,
        val categories: List<AECategory>?,
        val performers: List<AEPerformer>?
    )

    private data class AEPerformer(val name: String?)

    companion object {
        private val nonceRegex = Regex("NONCE\\s*=\\s*\"([^\"]+)\"")
        private val sourceIdRegex = Regex("PRIMARY_ID\\s*=\\s*(\\d+)")
    }
}
