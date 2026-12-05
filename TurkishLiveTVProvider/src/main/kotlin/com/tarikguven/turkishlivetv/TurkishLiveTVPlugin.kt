package com.tarikguven.turkishlivetv

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class TurkishLiveTVPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(TurkishLiveTVProvider())
    }
}
