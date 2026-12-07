package com.laterbox.app.auth

import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

internal object AppCheckProviderResolver {
    fun resolve(): AppCheckProviderFactory = PlayIntegrityAppCheckProviderFactory.getInstance()
}
