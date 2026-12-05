// Sürüm: tam sayı. Her yeni yayınlamada 1 artırın (ör. 1 -> 2).
version = 1

cloudstream {
    description = "Archive.org: ücretsiz ve yasal filmler, diziler, klasik TV ve animeler"
    authors = listOf("tarikguven")

    /**
     * 0: Down, 1: Ok, 2: Slow, 3: Beta-only
     */
    status = 1

    tvTypes = listOf("Movie", "TvSeries")
    language = "tr"

    iconUrl = "https://www.google.com/s2/favicons?domain=archive.org&sz=%size%"
}
