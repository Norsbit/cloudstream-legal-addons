package com.tarikguven.archiveorg

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class ArchiveOrgPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(ArchiveOrgProvider())
    }
}
