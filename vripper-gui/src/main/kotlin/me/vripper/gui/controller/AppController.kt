package me.vripper.gui.controller

import me.vripper.gui.fx.Controller
import me.vripper.gui.utils.EndpointGateway
import me.vripper.services.IPostCommandEndpoint

class AppController : Controller() {
    suspend fun scan(postLinks: String) {
        EndpointGateway.command("links.scan") {
            scanLinks(postLinks, IPostCommandEndpoint.ScanOrigin.DROPPED)
        }
    }
}
