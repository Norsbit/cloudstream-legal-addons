package com.tarikguven.puhutv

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
 * puhutv — Türkiye'nin önde gelen yerli dizi/film platformu (Doğuş Yayın Grubu).
 *
 * Tüm veriler puhutv'nin kendi web sitesi ve resmi video servisinden
 * (appservice.puhutv.com, dygvideo.dygdigital.com) alınmıştır.
 * Yalnızca ücretsiz/erişilebilir içerik oynatılır.
 */
class PuhuTVProvider : MainAPI() {

    override var mainUrl = "https://puhutv.com"
    override var name = "puhutv"
    override var lang = "tr"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)
    override val hasMainPage = true

    private val mapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val videoInfoUrl = "https://dygvideo.dygdigital.com/api/video_info"

    // ---------- JSON modelleri (esnek: bilinmeyen alanlar yok sayılır) ----------

    private data class NextData(val props: Props?)
    private data class Props(val pageProps: PageProps?)
    private data class PageProps(
        val data: HomeRoot? = null,
        val details: DetailsHolder? = null,
        val allEpisodes: List<EpisodeItem>? = null,
        val movieAssets: AssetHolder? = null,
    )

    // Ana sayfa
    private data class HomeRoot(val data: HomeInner?)
    private data class HomeInner(val container_items: List<Container>?)
    private data class Container(
        val slug: String? = null,
        val display_name: String? = null,
        val type: String? = null,
        val items: List<HomeItem>? = null,
    )
    private data class HomeItem(
        val name: String? = null,
        val image: String? = null,
        val type: String? = null,
        val meta: Map<String, Any?>? = null,
        val to_watch_asset_slug: String? = null,
    )

    // Detay sayfası
    private data class DetailsHolder(val data: Details?)
    private data class Details(
        val name: String? = null,
        val image: String? = null,
        val type: String? = null,
        val slug: String? = null,
        val meta: Map<String, Any?>? = null,
        val to_watch_asset_slug: String? = null,
    )
    private data class EpisodeItem(val title: String? = null, val slug: String? = null)

    // İzleme sayfası
    private data class AssetHolder(val data: Asset?)
    private data class Asset(
        val video_id: String? = null,
        val title: String? = null,
        val image: String? = null,
        val type: String? = null,
        val serie_slug: String? = null,
        val display_name: String? = null,
    )

    // Video bilgisi servisi
    private data class VideoInfo(val data: VideoData?)
    private data class VideoData(val title: String? = null, val flavors: Flavors?)
    private data class Flavors(val hls: String?)

    // Arama
    private data class SearchRoot(val total_count: Int?, val data: List<SearchItem>?)
    private data class SearchItem(
        val name: String? = null,
        val slug: String? = null,
        val images: Map<String, Any?>? = null,
        val groups: List<Group>? = null,
        val is_movie: Boolean? = null,
        val short_description: String? = null,
    )
    private data class Group(val name: String? = null, val display_name: String? = null)

    // ---------- Yardımcılar ----------

    /** Next.js sayfasındaki __NEXT_DATA__ JSON'unu çözer */
    private suspend fun fetchPage(url: String): PageProps {
        val html = app.get(url).text
        val match = Regex("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)
            .find(html) ?: return PageProps()
        return mapper.readValue<NextData>(match.groupValues[1]).props?.pageProps ?: PageProps()
    }

    private fun poster(url: String?): String? =
        url?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("http")) it else "https://$it" }

    private fun metaSlug(meta: Map<String, Any?>?): String? = meta?.get("slug") as? String

    private fun isMovieType(type: String?): Boolean =
        type == "title_movie" || type == "life_movie" || type == "asset_movie"

    /** slug → başlık (display_name yoksa) */
    private fun titleFromSlug(slug: String): String =
        slug.substringAfterLast('/').replace('-', ' ')
            .split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    // ---------- Ana sayfa ----------

    override val mainPage = mainPageOf(
        "one-cikanlar" to "Öne Çıkanlar",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val props = fetchPage(mainUrl)
        val containers = props.data?.data?.container_items ?: emptyList()

        val lists = containers.mapNotNull { c ->
            val type = c.type ?: return@mapNotNull null
            // Yalnızca gezilebilir içerik satırları (fragman/tema/canlı hariç)
            if (type != "poster" && type != "spotlight") return@mapNotNull null
            val items = c.items ?: emptyList()
            if (items.isEmpty()) return@mapNotNull null

            val title = c.display_name ?: c.slug?.let { titleFromSlug(it) } ?: return@mapNotNull null
            val responses = items.mapNotNull { item -> item.toSearchResponse() }
            if (responses.isEmpty()) return@mapNotNull null
            HomePageList(title, responses, isHorizontalImages = type == "poster")
        }

        return newHomePageResponse(lists, hasNext = false)
    }

    private fun HomeItem.toSearchResponse(): SearchResponse? {
        // İzleme slug'ı yoksa meta.slug (detay) kullan
        val url = to_watch_asset_slug ?: metaSlug(meta) ?: return null
        val title = name ?: return null
        val img = poster(image)
        return if (isMovieType(type)) {
            newMovieSearchResponse(title, url, fix = false) { posterUrl = img }
        } else {
            // Çoğu içerik dizi; load() doğru tipi kesinleştirir
            newTvSeriesSearchResponse(title, url, fix = false) { posterUrl = img }
        }
    }

    // ---------- Arama ----------

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        val q = query.trim()
        if (q.isEmpty()) return emptyList<SearchResponse>().toNewSearchResponseList()

        val url = "https://appservice.puhutv.com/search/search?query=${
            q.replace(" ", "%20").encodeUriQuery()
        }"
        val text = app.get(url).text
        val root = runCatching { mapper.readValue<SearchRoot>(text) }.getOrNull()
        val items = root?.data ?: return emptyList<SearchResponse>().toNewSearchResponseList()

        return items.mapNotNull { item ->
            val title = item.name ?: return@mapNotNull null
            val slug = item.slug ?: return@mapNotNull null
            val img = poster(item.images?.get("main_16_9") as? String)
            val isMovie = item.is_movie == true ||
                item.groups?.any { it.name == "movie" } == true

            if (isMovie) {
                newMovieSearchResponse(title, slug, fix = false) { posterUrl = img }
            } else {
                newTvSeriesSearchResponse(title, slug, fix = false) { posterUrl = img }
            }
        }.toNewSearchResponseList()
    }

    private fun String.encodeUriQuery(): String =
        java.net.URLEncoder.encode(this, "UTF-8")

    // ---------- Detay / yükleme ----------

    override suspend fun load(url: String): LoadResponse {
        val slug = url.trim('/').substringAfterLast('/')
        val props = fetchPage("$mainUrl/$slug")

        // İzleme sayfası (bölüm veya film)
        val asset = props.movieAssets?.data
        if (asset != null) {
            val isEpisode = asset.type == "asset_episode"
            if (!isEpisode) {
                // Film
                val details = props.details?.data
                val title = asset.title ?: details?.name ?: slug
                val img = poster(asset.image ?: details?.image)
                return newMovieLoadResponse(title, slug, TvType.Movie, slug) {
                    posterUrl = img
                    plot = details?.meta?.get("description") as? String
                }
            }
            // Dizi: tüm bölümleri detay sayfasından al
            val serieSlug = asset.serie_slug ?: slug
            return loadSeries(serieSlug, fallbackTitle = asset.title)
        }

        // Detay sayfası
        val details = props.details?.data
            ?: throw IllegalArgumentException("İçerik bulunamadı: $slug")

        val title = details.name ?: slug
        val img = poster(details.image)
        val plot = details.meta?.get("description") as? String

        if (isMovieType(details.type)) {
            val watchSlug = details.to_watch_asset_slug ?: slug
            return newMovieLoadResponse(title, slug, TvType.Movie, watchSlug) {
                posterUrl = img
                this.plot = plot
            }
        }

        // Dizi
        val episodes = props.allEpisodes ?: emptyList()
        return newTvSeriesLoadResponse(title, slug, TvType.TvSeries, episodes.mapNotNull { ep ->
            val epSlug = ep.slug ?: return@mapNotNull null
            newEpisode(epSlug) {
                name = ep.title ?: epSlug
            }
        }) {
            posterUrl = img
            this.plot = plot
        }
    }

    private suspend fun loadSeries(serieSlug: String, fallbackTitle: String?): LoadResponse {
        val props = fetchPage("$mainUrl/$serieSlug")
        val details = props.details?.data
        val title = details?.name ?: fallbackTitle ?: serieSlug
        val img = poster(details?.image)
        val plot = details?.meta?.get("description") as? String

        val episodes = (props.allEpisodes ?: emptyList()).mapNotNull { ep ->
            val epSlug = ep.slug ?: return@mapNotNull null
            newEpisode(epSlug) {
                name = ep.title ?: epSlug
            }
        }

        return newTvSeriesLoadResponse(title, serieSlug, TvType.TvSeries, episodes) {
            posterUrl = img
            this.plot = plot
        }
    }

    // ---------- Oynatma ----------

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val slug = data.trim('/').substringAfterLast('/')

        // 1) video_id'yi izleme sayfasından al (data doğrudan video_id ise kullan)
        val videoId = if (slug.startsWith("PUHU_")) slug else {
            val props = fetchPage("$mainUrl/$slug")
            props.movieAssets?.data?.video_id
        } ?: return false

        // 2) Resmi video bilgi servisinden HLS akışını al
        val url = "$videoInfoUrl?akamai=true&PublisherId=29" +
            "&ReferenceId=$videoId&SecretKey=${SECRET_KEY}"
        val text = app.get(url).text
        val info = runCatching { mapper.readValue<VideoInfo>(text) }.getOrNull()
        val hls = info?.data?.flavors?.hls ?: return false

        callback(
            newExtractorLink(name, info.data.title ?: name, hls, ExtractorLinkType.M3U8)
        )
        return true
    }

    private companion object {
        // puhutv resmi player'ının kullandığı genel servis anahtarı
        const val SECRET_KEY = "NtvApiSecret2014*"
    }
}
