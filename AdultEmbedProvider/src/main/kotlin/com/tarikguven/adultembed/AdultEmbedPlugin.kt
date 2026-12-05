package com.tarikguven.adultembed

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class AdultEmbedPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(AdultEmbedProvider())
    }
}
