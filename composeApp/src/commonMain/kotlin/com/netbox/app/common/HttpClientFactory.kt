package com.netbox.app.common

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/**
 * Creates an HttpClient backed by the platform's TLS-capable engine:
 * - Android: Ktor CIO (JVM TLS)
 * - iOS: Ktor Darwin (NSURLSession; CIO on Kotlin/Native has no TLS support)
 */
expect fun createPlatformHttpClient(config: HttpClientConfig<*>.() -> Unit = {}): HttpClient
