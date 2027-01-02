package me.vripper.gui

import me.vripper.gui.services.GrpcEndpointService
import me.vripper.services.EndpointGuardedService
import me.vripper.services.IAppEndpointService
import org.koin.core.qualifier.named
import org.koin.dsl.module

val guiModule = module {
    single<IAppEndpointService>(named("remoteAppEndpointService")) {
        EndpointGuardedService(GrpcEndpointService())
    }
}

val modules = module {
    includes(me.vripper.coreModule, guiModule)
}