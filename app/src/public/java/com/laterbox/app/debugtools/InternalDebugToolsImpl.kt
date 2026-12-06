package com.laterbox.app.debugtools

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.laterbox.app.di.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/**
 * Public-flavor no-op implementation.
 * Ensures developer tools UI, staging switcher, and diagnostics are compiled out of public builds.
 */
class InternalDebugToolsImpl(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") okHttpClientProvider: () -> OkHttpClient,
) : InternalDebugTools {

    override val isEnabled: Boolean = false

    private val _environmentStatus = MutableStateFlow(
        InternalEnvironmentStatus(
            environment = BackendEnvironment.PRODUCTION,
            stagingUrl = "",
            stagingState = StagingConfigState.NOT_CONFIGURED,
            activeBaseUrl = "",
        )
    )
    override val environmentStatus: StateFlow<InternalEnvironmentStatus> = _environmentStatus.asStateFlow()

    override fun resolveActiveBackendBaseUrl(fallbackUrl: String): String = fallbackUrl

    override fun isBackendOperationAllowed(): Boolean = true

    override fun isAnalyticsAllowed(): Boolean = true

    override fun probeStagingIfNeeded() = Unit

    @Composable
    override fun PersistentEnvironmentBar(
        onOpenDeveloperTools: () -> Unit,
        modifier: Modifier,
    ) = Unit

    @Composable
    override fun SettingsDeveloperToolsEntry(
        onOpenDeveloperTools: () -> Unit,
    ) = Unit

    @Composable
    override fun DeveloperToolsDestinationScreen(
        appContainer: AppContainer,
        onBackClick: () -> Unit,
        onCheckForUpdates: () -> Unit,
        isCheckingUpdate: Boolean,
    ) = Unit
}
