package me.vripper.host

import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * Single lookup point for image host strategies. Replaces scattered `getKoin().getAll()`
 * calls and the host-id special cases that used to live inside [Host].
 */
internal class HostRegistry(hosts: List<Host>) {
    private val hosts: List<Host> = hosts.toList()

    fun all(): List<Host> = hosts

    fun findSupported(value: String): Host? =
        hosts.firstOrNull { it.isSupported(value) }

    fun requireSupported(url: String): Host =
        findSupported(url) ?: throw NoSuchElementException("No host supports url $url")

    companion object {
        fun fromKoin(component: KoinComponent): HostRegistry =
            runCatching { component.getKoin().get<HostRegistry>() }
                .getOrElse { HostRegistry(component.getKoin().getAll()) }
    }
}
