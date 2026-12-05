package com.tarikguven.tabii

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class TabiiPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(TabiiProvider())
    }
}
