package com.netbox.app.state

import com.netbox.app.backend.NetBoxBackend
import com.netbox.app.backend.createNetBoxBackend

/** Global access point for the active platform backend, initialized once at app startup. */
object AppState {
    val backend: NetBoxBackend by lazy { createNetBoxBackend() }
}
