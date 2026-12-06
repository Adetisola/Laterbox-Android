package com.laterbox.app.debugtools

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.laterbox.app.di.AppContainer
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxShapeTokens
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient

class InternalDebugToolsImpl(
    context: Context,
    okHttpClientProvider: () -> OkHttpClient,
) : InternalDebugTools {

    private val manager = InternalEnvironmentManager(
        context = context,
        okHttpClientProvider = okHttpClientProvider,
    )

    override val isEnabled: Boolean = true
    override val environmentStatus: StateFlow<InternalEnvironmentStatus> = manager.status

    override fun resolveActiveBackendBaseUrl(fallbackUrl: String): String =
        manager.resolveActiveBackendBaseUrl(fallbackUrl)

    override fun isBackendOperationAllowed(): Boolean =
        manager.isBackendOperationAllowed()

    override fun isAnalyticsAllowed(): Boolean =
        manager.isAnalyticsAllowed()

    override fun probeStagingIfNeeded() {
        manager.probeStagingIfNeeded()
    }

    @Composable
    override fun PersistentEnvironmentBar(
        onOpenDeveloperTools: () -> Unit,
        modifier: Modifier,
    ) {
        val status by environmentStatus.collectAsState()
        val accent = environmentBadgeColor(status)
        val typography = LaterboxTheme.typography

        Row(
            modifier = modifier
                .fillMaxWidth()
                .background(accent.copy(alpha = 0.16f))
                .clickable(role = Role.Button, onClick = onOpenDeveloperTools)
                .padding(horizontal = 14.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "DEBUG • ${status.indicatorLabel}",
                style = typography.metaText.copy(fontWeight = FontWeight.Bold),
                color = accent,
            )
            Text(
                text = "Dev Tools ›",
                style = typography.metaText.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
            )
        }
    }

    @Composable
    override fun SettingsDeveloperToolsEntry(
        onOpenDeveloperTools: () -> Unit,
    ) {
        val colors = LaterboxTheme.colors
        val typography = LaterboxTheme.typography
        val spacing = LaterboxTheme.spacing
        val status by environmentStatus.collectAsState()
        val accent = Color(0xFF38BDF8)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(spacing.radiusMedium))
                .background(colors.surfacePrimary)
                .border(spacing.hairline, accent.copy(alpha = 0.45f), RoundedCornerShape(spacing.radiusMedium))
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Developer Tools",
                    onClick = onOpenDeveloperTools,
                )
                .padding(horizontal = spacing.md, vertical = spacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(LaterboxShapeTokens.IconButton)
                        .background(Color(0xFF0D243C)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = LaterboxIcons.Settings),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = accent,
                    )
                }

                Spacer(modifier = Modifier.width(spacing.md))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Developer Tools",
                        style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Environment: ${status.indicatorLabel}",
                        style = typography.metaText,
                        color = environmentBadgeColor(status),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = Modifier.width(spacing.xs))

                Icon(
                    painter = painterResource(id = LaterboxIcons.ChevronRight),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = colors.textSecondary.copy(alpha = 0.6f),
                )
            }
        }
    }

    @Composable
    override fun DeveloperToolsDestinationScreen(
        appContainer: AppContainer,
        onBackClick: () -> Unit,
        onCheckForUpdates: () -> Unit,
        isCheckingUpdate: Boolean,
    ) {
        DeveloperToolsScreen(
            environmentManager = manager,
            appContainer = appContainer,
            onBackClick = onBackClick,
            onCheckForUpdates = onCheckForUpdates,
            isCheckingUpdate = isCheckingUpdate,
        )
    }
}
