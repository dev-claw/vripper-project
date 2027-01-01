package me.vripper.tls

/** Runtime view of the server's direct TLS listener configuration, if any. */
object ServerTlsRuntime {
    @Volatile
    var certificate: CertificateInfo? = null
}
