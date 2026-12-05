package com.tarikguven.tabii

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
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
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.toNewSearchResponseList
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink

/**
 * Tabii — TRT'nin resmi dijital içerik platformu (tabii.com).
 *
 * Tüm veriler tabii.com'un kendi sayfalarından (SSR) ve resmi içerik
 * API'sinden (eu1.tabii.com/apigateway) alınmıştır. Video akışları
 * platformun public video CDN'i üzerinden sunulur.
 */
class TabiiProvider : MainAPI() {

    override var mainUrl = "https://www.tabii.com"
    override var name = "Tabii"
    override var lang = "tr"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)
    override val hasMainPage = true

    private val mapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val apiBase = "https://eu1.tabii.com/apigateway"
    private val deviceId = "7f3e9a1c-5b2d-4e8f-9a6c-1d2e3f4a5b6c"

    // ---------- JSON modelleri ----------

    // SSR ana sayfa (Next.js)
    private data class NextData(val props: Props?)
    private data class Props(val pageProps: PageProps?)
    private data class PageProps(val data: HomeData?)
    private data class HomeData(val promoter: List<Promoter>?)
    private data class Promoter(val title: String?, val items: List<PromoterItem>?)
    private data class PromoterItem(
        val id: Int? = null,
        val slug: String? = null,
        val title: String? = null,
        val description: String? = null,
        val images: List<CmsImage>? = null,
    )
    private data class CmsImage(val imageType: String? = null, val name: String? = null)

    // İçerik detayı (public catalog API)
    private data class ShowRoot(val data: Show?)
    private data class Show(
        val contentType: String? = null,
        val title: String? = null,
        val description: String? = null,
        val madeYear: Int? = null,
        val images: List<CmsImage>? = null,
        val genres: List<Genre>? = null,
        val seasons: List<Season>? = null,
        val currentContent: CurrentContent? = null,
    )
    private data class Genre(val name: String? = null, val title: String? = null)
    private data class Season(val seasonNumber: Int? = null, val episodes: List<Episode>? = null)
    private data class Episode(
        val id: Long? = null,
        val title: String? = null,
        val description: String? = null,
        val duration: Int? = null,
        val episodeNumber: Int? = null,
        val media: List<Media>? = null,
    )
    private data class CurrentContent(
        val title: String? = null,
        val duration: Int? = null,
        val media: List<Media>? = null,
    )
    private data class Media(
        val type: String? = null,
        val parentId: Long? = null,
        val id: Long? = null,
    )

    // ---------- Yardımcılar ----------

    private suspend fun apiGet(path: String): String =
        app.get(
            "$apiBase/$path",
            headers = mapOf("Device-Id" to deviceId, "Accept" to "application/json")
        ).text

    /** Görsel adından public CDN URL'i */
    private fun imageUrl(images: List<CmsImage>?): String? {
        val name = images?.firstOrNull()?.name ?: return null
        return "https://cms-rotf-api.tabii.com/r/int/w400/q81/$name"
    }

    /** Bölüm/film medyası → "parentId/mediaId" (HLS akış anahtarı) */
    private fun hlsKey(media: List<Media>?): String? =
        media?.firstOrNull { it.type == "hls" && it.parentId != null && it.id != null }
            ?.let { "${it.parentId}/${it.id}" }

    // ---------- Ana sayfa ----------

    override val mainPage = mainPageOf(
        "home" to "Tabii",
    )

    private suspend fun fetchPromoter(): List<Promoter> {
        val html = app.get("$mainUrl/").text
        val match = Regex(
            "<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>",
            RegexOption.DOT_MATCHES_ALL
        ).find(html) ?: return emptyList()
        val data = runCatching {
            mapper.readValue<NextData>(match.groupValues[1])
        }.getOrNull()?.props?.pageProps?.data ?: return emptyList()
        return data.promoter ?: emptyList()
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val promoters = fetchPromoter()
        val lists = promoters.mapNotNull { p ->
            val title = p.title ?: return@mapNotNull null
            val items = p.items ?: emptyList()
            val responses = items.mapNotNull { it.toSearchResponse() }
            if (responses.isEmpty()) return@mapNotNull null
            HomePageList(title, responses, isHorizontalImages = true)
        }
        return newHomePageResponse(lists, hasNext = false)
    }

    private fun PromoterItem.toSearchResponse(): SearchResponse? {
        val id = id ?: return null
        val title = title ?: return null
        val img = imageUrl(images)
        return if (id > 0 && isLikelyMovie()) {
            newMovieSearchResponse(title, "$id", fix = false) { posterUrl = img }
        } else {
            newTvSeriesSearchResponse(title, "$id", fix = false) { posterUrl = img }
        }
    }

    /** SSR öğesinde tür bilgisi yok; load() doğru tipi kesinleştirir */
    private fun PromoterItem.isLikelyMovie(): Boolean = false

    // ---------- Arama ----------

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        val q = query.trim()
        if (q.isEmpty()) return emptyList<SearchResponse>().toNewSearchResponseList()

        // Arama API'si oturum istiyor; ana sayfa kataloğu üzerinde yerel filtre
        val promoters = fetchPromoter()
        val seen = HashSet<Long>()
        val results = mutableListOf<SearchResponse>()
        for (p in promoters) {
            for (item in p.items ?: emptyList()) {
                val id = item.id?.toLong() ?: continue
                if (!seen.add(id)) continue
                val title = item.title ?: continue
                val match = title.contains(q, ignoreCase = true) ||
                    (item.slug?.contains(q, ignoreCase = true) == true)
                if (match) item.toSearchResponse()?.let { results.add(it) }
            }
        }
        return results.toNewSearchResponseList()
    }

    // ---------- Detay ----------

    override suspend fun load(url: String): LoadResponse {
        val id = url.trim('/').substringAfterLast('/')
        val text = apiGet("catalog/v1/public/shows/$id")
        val show = mapper.readValue<ShowRoot>(text).data
            ?: throw IllegalArgumentException("İçerik bulunamadı: $id")

        val title = show.title ?: id
        val img = imageUrl(show.images)
        val plot = show.description
        val year = show.madeYear
        val genres = show.genres?.mapNotNull { it.name ?: it.title }

        if (show.contentType == "movie") {
            val key = hlsKey(show.currentContent?.media)
                ?: throw IllegalStateException("Video akışı bulunamadı: $title")
            return newMovieLoadResponse(title, id, TvType.Movie, key) {
                posterUrl = img
                this.plot = plot
                this.year = year
                this.tags = genres
            }
        }

        // Dizi: tüm sezon ve bölümler
        val episodes = (show.seasons ?: emptyList()).flatMap { season ->
            (season.episodes ?: emptyList()).mapNotNull { ep ->
                val key = hlsKey(ep.media) ?: return@mapNotNull null
                newEpisode(key) {
                    name = ep.title ?: "Bölüm ${ep.episodeNumber ?: ""}"
                    this.season = season.seasonNumber
                    this.episode = ep.episodeNumber
                    description = ep.description
                    runTime = ep.duration?.div(60)
                }
            }
        }

        return newTvSeriesLoadResponse(title, id, TvType.TvSeries, episodes) {
            posterUrl = img
            this.plot = plot
            this.year = year
            this.tags = genres
        }
    }

    // ---------- Oynatma ----------

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // data = "parentId/mediaId" (fixUrl sonrası tam URL da olabilir)
        val parts = data.split("/").filter { it.isNotBlank() }.takeLast(2)
        if (parts.size != 2) return false
        val (parentId, mediaId) = parts
        val streamUrl = "$apiBase/pbr/v1/media/$parentId/$mediaId.m3u8"

        // Akışın erişilebilir olduğunu doğrula
        val probe = runCatching {
            app.get(streamUrl, headers = mapOf("Device-Id" to deviceId)).text
        }.getOrNull() ?: return false
        if (!probe.contains("#EXTM3U")) return false

        callback(
            newExtractorLink(name, name, streamUrl, ExtractorLinkType.M3U8)
        )
        return true
    }
}
