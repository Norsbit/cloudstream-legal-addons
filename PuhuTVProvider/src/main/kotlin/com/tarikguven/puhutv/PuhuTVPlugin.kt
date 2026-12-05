package com.tarikguven.puhutv

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class PuhuTVPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(PuhuTVProvider())
    }
}
