package com.laterbox.app.debugtools

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.laterbox.app.di.AppContainer
import kotlinx.coroutines.flow.StateFlow

enum class BackendEnvironment {
    STAGING,
    PRODUCTION,
}

enum class StagingConfigState {
    NOT_CONFIGURED,
    READY,
    REACHABLE,
    UNREACHABLE,
}

data class InternalEnvironmentStatus(
    val environment: BackendEnvironment = BackendEnvironment.STAGING,
    val stagingUrl: String = "",
    val stagingState: StagingConfigState = StagingConfigState.NOT_CONFIGURED,
    val activeBaseUrl: String = "",
    val lastProbeCode: Int? = null,
    val lastProbeError: String? = null,
    val isProbing: Boolean = false,
) {
    val isDestructiveToolsEnabled: Boolean
        get() = environment == BackendEnvironment.STAGING

    val isStagingNotConfigured: Boolean
        get() = environment == BackendEnvironment.STAGING &&
            (stagingUrl.isBlank() || stagingState == StagingConfigState.NOT_CONFIGURED)

    val indicatorLabel: String
        get() = when {
            environment == BackendEnvironment.PRODUCTION -> "PRODUCTION"
            isStagingNotConfigured -> "STAGING — NOT CONFIGURED"
            else -> "STAGING"
        }
}

interface InternalDebugTools {
    val isEnabled: Boolean
    val environmentStatus: StateFlow<InternalEnvironmentStatus>

    fun resolveActiveBackendBaseUrl(fallbackUrl: String): String
    fun isBackendOperationAllowed(): Boolean
    fun isAnalyticsAllowed(): Boolean
    fun probeStagingIfNeeded()

    @Composable
    fun PersistentEnvironmentBar(
        onOpenDeveloperTools: () -> Unit,
        modifier: Modifier = Modifier,
    )

    @Composable
    fun SettingsDeveloperToolsEntry(
        onOpenDeveloperTools: () -> Unit,
    )

    @Composable
    fun DeveloperToolsDestinationScreen(
        appContainer: AppContainer,
        onBackClick: () -> Unit,
        onCheckForUpdates: () -> Unit,
        isCheckingUpdate: Boolean,
    )
}
