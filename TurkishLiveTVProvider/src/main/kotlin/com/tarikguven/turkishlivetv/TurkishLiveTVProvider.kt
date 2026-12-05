package com.tarikguven.turkishlivetv

import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newLiveStreamLoadResponse
import com.lagradost.cloudstream3.toNewSearchResponseList
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink

/**
 * Türkiye'nin en popüler yerli TV kanallarını resmi canlı akışlarıyla sunan
 * CloudStream 3 Live provider'ı.
 *
 * Tüm akışlar kanalların/resmi yayıncıların CDN'lerinden alınmıştır
 * (medya.trt.com.tr, daioncdn, ercdn, duhnet, ensonhaber vb.).
 */
class TurkishLiveTVProvider : MainAPI() {

    override var mainUrl = "https://github.com/Norsbit/cloudstream-legal-addons"
    override var name = "Türkçe Canlı TV"
    override val supportedTypes = setOf(TvType.Live)
    override var lang = "tr"
    override val hasMainPage = true

    /** Kanal kaydı: tek satırlık kimlik + resmi canlı akış URL'si */
    data class Channel(
        val id: String,
        val name: String,
        val group: String,
        val streamUrl: String,
        val logo: String? = null,
    )

    private fun logo(file: String): String =
        "https://raw.githubusercontent.com/tv-logo/tv-logos/main/countries/turkey/$file"

    /** Doğrulanmış resmi akışlar — grup anahtarları mainPage ile eşleşir */
    private val channels: List<Channel> = listOf(
        // ————— Ulusal —————
        Channel("trt1", "TRT 1", "ulusal", "https://tv-trt1.medya.trt.com.tr/master.m3u8", logo("trt-1-tr.png")),
        Channel("atv", "ATV", "ulusal", "https://rnttwmjcin.turknet.ercdn.net/lcpmvefbyo/atv/atv.m3u8", logo("atv-tr.png")),
        Channel("now", "NOW", "ulusal", "https://uycyyuuzyh.turknet.ercdn.net/nphindgytw/nowtv/nowtv.m3u8", logo("now-tr.png")),
        Channel("kanald", "Kanal D", "ulusal", "https://demiroren.daioncdn.net/kanald/kanald.m3u8?app=kanald_web&ce=3", logo("kanal-d-tr.png")),
        Channel("startv", "Star TV", "ulusal", "https://dogus.daioncdn.net/startv/startv_720p.m3u8?app=a20ac41e-bdc3-4aa1-934d-26b484480ac9&ce=3", logo("star-tv-tr.png")),
        Channel("showtv", "Show TV", "ulusal", "https://ciner.daioncdn.net/showtv/showtv.m3u8?ce=3&app=4bc856ef-4c68-4a94-bc87-37dfaaa66558&st=RBzhSuGauna0OGld-DJUVA&e=1664766175&tv=1", logo("show-tr.png")),
        Channel("tv8", "TV8", "ulusal", "https://tv8.daioncdn.net/tv8/tv8.m3u8?app=7ddc255a-ef47-4e81-ab14-c0e5f2949788&ce=3", logo("tv8-tr.png")),
        Channel("tv85", "TV8,5", "ulusal", "https://tv8.daioncdn.net/tv8bucuk/tv8bucuk.m3u8?app=tv8bucuk_web&ce=3", logo("tv85-tr.png")),
        Channel("teve2", "teve2", "ulusal", "https://demiroren.daioncdn.net/teve2/teve2.m3u8?ce=3&app=6aab838a-437e-4a1b-bbd0-e30f79cdbbbd", logo("teve2-tr.png")),
        Channel("kanal7", "Kanal 7", "ulusal", "https://kanal7-live.daioncdn.net/kanal7/kanal7.m3u8", logo("kanal-7-tr.png")),
        Channel("tv2", "TV2", "ulusal", "https://tv2.duhnet.tv/S2/HLS_LIVE/tv2np/playlist.m3u8", logo("tv2-tr.png")),
        Channel("beyaztv", "Beyaz TV", "ulusal", "https://mn-nl.mncdn.com/blutv_beyaztv2/live.m3u8", logo("beyaz-tv-tr.png")),
        Channel("a2", "A2", "ulusal", "https://rnttwmjcin.turknet.ercdn.net/lcpmvefbyo/a2tv/a2tv.m3u8", logo("a2-tr.png")),
        Channel("showturk", "Show Türk", "ulusal", "https://rmtftbjlne.turknet.ercdn.net/bpeytmnqyp/showturk/showturk.m3u8", logo("show-turk-tr.png")),
        Channel("dreamturk", "Dream Türk", "ulusal", "https://live.duhnet.tv/S2/HLS_LIVE/dreamturknp/playlist.m3u8", logo("dream-turk-tr.png")),
        Channel("eurod", "Euro D", "ulusal", "https://live.duhnet.tv/S2/HLS_LIVE/eurodnp/playlist.m3u8", logo("euro-d-tr.png")),
        Channel("trt2", "TRT 2", "ulusal", "https://tv-trt2.medya.trt.com.tr/master.m3u8", logo("trt-2-tr.png")),
        Channel("trt3", "TRT 3", "ulusal", "https://tv-trt3.live.trt.com.tr/master.m3u8", logo("trt-3-tr.png")),

        // ————— Haber —————
        Channel("ntv", "NTV", "haber", "https://dogus.daioncdn.net/ntv/ntv.m3u8?app=ntv_web", logo("ntv-tr.png")),
        Channel("cnnturk", "CNN Türk", "haber", "http://85.117.61.84/cnnturk/index.m3u8", logo("cnn-turk-tr.png")),
        Channel("haberturk", "Habertürk TV", "haber", "https://tv.ensonhaber.com/haberturk/haberturk.m3u8", logo("haberturk-tr.png")),
        Channel("ahaber", "A Haber", "haber", "https://rnttwmjcin.turknet.ercdn.net/lcpmvefbyo/ahaber/ahaber.m3u8", logo("a-haber-tr.png")),
        Channel("trthaber", "TRT Haber", "haber", "https://tv-trthaber.medya.trt.com.tr/master.m3u8", logo("trt-haber-tr.png")),
        Channel("halktv", "Halk TV", "haber", "https://halktv-live.daioncdn.net/halktv/halktv.m3u8", logo("halk-tv-tr.png")),
        Channel("tgrt", "TGRT Haber", "haber", "https://canli.tgrthaber.com/tgrt.m3u8", logo("tgrt-haber-tr.png")),
        Channel("ekoturk", "Ekotürk", "haber", "https://cdn.ekoturk.net/hls/master.m3u8", logo("ekoturk-tr.png")),
        Channel("bloomberght", "Bloomberg HT", "haber", "https://tv.ensonhaber.com/bloomberght/bloomberght.m3u8", logo("bloomberg-ht-tr.png")),
        Channel("tv100", "TV100", "haber", "https://tv.ensonhaber.com/tv100/tv100.m3u8", logo("tv100-tr.png")),
        Channel("haberglobal", "Haber Global", "haber", "https://tv.ensonhaber.com/haberglobal/haberglobal.m3u8"),
        Channel("tv24", "24 TV", "haber", "https://tv.ensonhaber.com/tv24/tv24.m3u8", logo("24-tr.png")),
        Channel("benguturk", "Bengütürk", "haber", "https://tv.ensonhaber.com/benguturk/benguturk.m3u8"),
        Channel("krt", "KRT TV", "haber", "https://raw.githubusercontent.com/yaskar661-lgtm/stream/refs/heads/main/filbox/krthd.m3u8", logo("krt-tr.png")),
        Channel("sozcutv", "Sözcü TV", "haber", "https://raw.githubusercontent.com/yaskar661-lgtm/stream/refs/heads/main/filbox/szchd.m3u8"),
        Channel("tbmm", "TBMM TV", "haber", "https://meclistv-live.ercdn.net/meclistv/meclistv.m3u8", logo("tbmm-tv-tr.png")),

        // ————— Spor —————
        Channel("aspor", "A Spor", "spor", "https://rnttwmjcin.turknet.ercdn.net/lcpmvefbyo/aspor/aspor.m3u8", logo("a-spor-tr.png")),
        Channel("trtspor", "TRT Spor", "spor", "https://tv-trtspor1.medya.trt.com.tr/master.m3u8", logo("trt-spor-tr.png")),
        Channel("trtsporyildiz", "TRT Spor Yıldız", "spor", "https://tv-trtspor2.medya.trt.com.tr/master.m3u8", logo("trt-spor-yildiz-tr.png")),
        Channel("htspor", "HT Spor", "spor", "https://ciner.daioncdn.net/ht-spor/ht-spor.m3u8?app=web"),
        Channel("tjk", "TJK TV", "spor", "https://tjktv-live.tjk.org/tjktv.m3u8", logo("tjk-tv-tr.png")),

        // ————— Çocuk & Gençlik —————
        Channel("trtcocuk", "TRT Çocuk", "cocuk", "https://tv-trtcocuk.medya.trt.com.tr/master.m3u8", logo("trt-cocuk-tr.png")),
        Channel("minikacocuk", "Minika Çocuk", "cocuk", "https://rnttwmjcin.turknet.ercdn.net/lcpmvefbyo/minikago_cocuk/minikago_cocuk.m3u8", logo("minika-cocuk-tr.png")),
        Channel("minikago", "Minika Go", "cocuk", "https://rnttwmjcin.turknet.ercdn.net/lcpmvefbyo/minikago/minikago.m3u8", logo("minika-go-tr.png")),
        Channel("spacetoon", "Spacetoon", "cocuk", "https://live-tr-next.spacetoongo.com/ST_TR_NEXT/hls/h7qefeiwfbjn1.m3u8"),
        Channel("trteba", "TRT EBA", "cocuk", "https://tv-e-okul01.medya.trt.com.tr/master.m3u8"),

        // ————— Müzik —————
        Channel("kralpop", "Kral Pop TV", "muzik", "https://dogus-live.daioncdn.net/kralpoptv/playlist.m3u8", logo("kral-pop-tr.png")),
        Channel("powerturk", "PowerTürk TV", "muzik", "https://livetv.powerapp.com.tr/powerturkTV/powerturkhd.smil/playlist.m3u8", logo("powerturk-tr.png")),
        Channel("powertv", "Power TV", "muzik", "https://livetv.powerapp.com.tr/powerTV/powerhd.smil/playlist.m3u8", logo("power-tv-tr.png")),
        Channel("trtmuzik", "TRT Müzik", "muzik", "https://tv-trtmuzik.medya.trt.com.tr/master.m3u8", logo("trt-muzik-tr.png")),

        // ————— Belgesel & Kültür —————
        Channel("trtbelgesel", "TRT Belgesel", "belgesel", "https://tv-trtbelgesel.medya.trt.com.tr/master.m3u8", logo("trt-belgesel-tr.png")),
        Channel("trtavaz", "TRT Avaz", "belgesel", "https://tv-trtavaz.medya.trt.com.tr/master.m3u8", logo("trt-avaz-tr.png")),
        Channel("trtkurdi", "TRT Kürdi", "belgesel", "https://tv-trtkurdi.medya.trt.com.tr/master.m3u8", logo("trt-kurdi-tr.png")),
        Channel("trtturk", "TRT Türk", "belgesel", "https://tv-trtturk.medya.trt.com.tr/master.m3u8", logo("trt-turk-tr.png")),
        Channel("trtarabi", "TRT Arabi", "belgesel", "https://tv-trtarabi.medya.trt.com.tr/master.m3u8", logo("trt-arabi-tr.png")),
        Channel("trtgenc", "TRT Genç", "belgesel", "https://tv-trtgenc.medya.trt.com.tr/master.m3u8", logo("trt-gen%C3%A7-tr.png")),
        Channel("trtworld", "TRT World", "belgesel", "https://tv-trtworld.medya.trt.com.tr/master.m3u8", logo("trt-world-tr.png")),
        Channel("diyanet", "Diyanet TV", "belgesel", "https://eustr73.mediatriple.net/videoonlylive/mtikoimxnztxlive/broadcast_5e3bf95a47e07.smil/playlist.m3u8", logo("diyanet-tv-tr.png")),

        // ————— Ekonomi —————
        Channel("apara", "A Para", "ekonomi", "https://rnttwmjcin.turknet.ercdn.net/lcpmvefbyo/apara/apara.m3u8", logo("a-para-tr.png")),
        Channel("cnbce", "CNBC-e", "ekonomi", "https://hnpsechtsc.turknet.ercdn.net/xpnvudnlsv/cnbc-e/cnbc-e.m3u8", logo("cnbc-e-tr.png")),

        // ————— Diğer —————
        Channel("ekoltv", "Ekol TV", "diger", "https://ekoltv-live.ercdn.net/ekoltv/ekoltv.m3u8"),
        Channel("tv41", "TV 41", "diger", "https://live.artidijitalmedya.com/artidijital_tv41/tv41/playlist.m3u8"),
        Channel("ilketv", "İlke TV", "diger", "https://stream.ilketv.com.tr/hls/ilkecanli.m3u8"),
        Channel("vavtv", "Vav TV", "diger", "https://playlist.fasttvcdn.com/pl/rfrk9821hdy9dayo8wfyha/kltr-sanat-tv/playlist.m3u8", logo("vav-tv-tr.png")),
    )

    override val mainPage = mainPageOf(
        "ulusal" to "Ulusal Kanallar",
        "haber" to "Haber",
        "spor" to "Spor",
        "cocuk" to "Çocuk & Gençlik",
        "muzik" to "Müzik",
        "belgesel" to "Belgesel & Kültür",
        "ekonomi" to "Ekonomi",
        "diger" to "Diğer",
    )

    private fun Channel.toSearch(): SearchResponse {
        return newLiveSearchResponse(name, id, TvType.Live, fix = false) {
            posterUrl = logo
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        // Canlı kanallar sayfalanmaz; grup anahtarı (request.data) ile filtrele
        val items = channels.filter { it.group == request.data }.map { it.toSearch() }
        return newHomePageResponse(
            HomePageList(request.name, items, isHorizontalImages = false),
            hasNext = false
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        val q = query.trim()
        if (q.isEmpty()) return emptyList<SearchResponse>().toNewSearchResponseList()
        return channels.filter {
            it.name.contains(q, ignoreCase = true) || it.group.contains(q, ignoreCase = true)
        }.map { it.toSearch() }.toNewSearchResponseList()
    }

    override suspend fun load(url: String): LoadResponse {
        val channel = channels.find { it.id == url }
            ?: throw IllegalArgumentException("Bilinmeyen kanal: $url")
        return newLiveStreamLoadResponse(channel.name, channel.id, channel.streamUrl) {
            posterUrl = channel.logo
            plot = "Canlı yayın • ${channel.name}"
            tags = listOf(channel.group)
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // data = resmi m3u8 akış URL'si (load() tarafından iletilir)
        if (data.isBlank()) return false
        callback(
            newExtractorLink(this.name, this.name, data) {
                type = ExtractorLinkType.M3U8
            }
        )
        return true
    }
}
