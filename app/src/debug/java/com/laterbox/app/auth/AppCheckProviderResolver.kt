package com.laterbox.app.auth

import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

internal object AppCheckProviderResolver {
    fun resolve(): AppCheckProviderFactory = DebugAppCheckProviderFactory.getInstance()
}
