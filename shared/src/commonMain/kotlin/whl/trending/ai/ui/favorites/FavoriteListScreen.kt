package whl.trending.ai.ui.favorites

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import trendingai.shared.generated.resources.Res
import trendingai.shared.generated.resources.back
import trendingai.shared.generated.resources.cancel
import trendingai.shared.generated.resources.confirm
import trendingai.shared.generated.resources.favorites
import trendingai.shared.generated.resources.favorites_delete_confirm
import trendingai.shared.generated.resources.favorites_empty
import trendingai.shared.generated.resources.favorites_empty_hint
import trendingai.shared.generated.resources.favorites_removed
import trendingai.shared.generated.resources.favorites_sign_in_hint
import trendingai.shared.generated.resources.sign_in
import whl.trending.ai.auth.AuthState
import whl.trending.ai.auth.globalAuthManager
import whl.trending.ai.data.local.globalSettingsManager
import whl.trending.ai.core.DigestPage
import whl.trending.ai.core.toDigestPage
import whl.trending.ai.data.model.FavoriteItem
import whl.trending.ai.data.repository.globalFavoriteRepository
import whl.trending.ai.ui.common.AiSummaryBox
import whl.trending.ai.ui.common.TrendingTopAppBar
import whl.trending.ai.ui.picks.SourceTag
import androidx.compose.material3.Scaffold

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoriteListScreen(
    onBack: () -> Unit,
    onOpenUrl: (url: String) -> Unit = {},
    onOpenDigest: (DigestPage) -> Unit = {}
) {
    val favorites by globalSettingsManager.favorites.collectAsState(emptyList())
    val authState by globalAuthManager.authState.collectAsState()
    // Unknown 时还不知道有没有登录，不提示，免得登录用户看到它闪一下
    val showSignInHint = globalAuthManager.isSupported &&
        (authState is AuthState.LoggedOut || authState is AuthState.Guest)

    Scaffold(
        topBar = {
            TrendingTopAppBar(
                title = { Text(stringResource(Res.string.favorites)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                }
            )
        }
    ) { innerPadding ->
        if (favorites.isEmpty()) {
            Box(
                modifier = Modifier.padding(innerPadding).fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(Res.string.favorites_empty),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(Res.string.favorites_empty_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.padding(innerPadding).fillMaxSize()
            ) {
                if (showSignInHint) {
                    item(key = "sign_in_hint") {
                        SignInHintCard(onSignIn = { globalAuthManager.signIn("favorites") })
                    }
                }
                itemsIndexed(
                    favorites,
                    key = { _, item -> item.url }
                ) { index, item ->
                    FavoriteCard(
                        item = item,
                        onClick = { handleFavoriteClick(item, onOpenUrl, onOpenDigest) },
                        onRemove = { globalFavoriteRepository.remove(item.url) }
                    )
                    if (index < favorites.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }
}

private fun handleFavoriteClick(
    item: FavoriteItem,
    onOpenUrl: (url: String) -> Unit,
    onOpenDigest: (DigestPage) -> Unit
) {
    // 三源都进解读页（与列表同一落点）；存量收藏无 externalId 时解读页会展示「暂无解读」+ 出路按钮
    if (item.source == "github" || item.source == "hackernews" || item.source == "producthunt") {
        onOpenDigest(item.toDigestPage())
        return
    }
    onOpenUrl(item.targetUrl)
}

/** 未登录时的提示：不登录的收藏换机或重装就丢。整卡可点，登录后自动消失。 */
@Composable
private fun SignInHintCard(onSignIn: () -> Unit) {
    OutlinedCard(
        onClick = onSignIn,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Outlined.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(Res.string.favorites_sign_in_hint),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(Res.string.sign_in),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun FavoriteCard(item: FavoriteItem, onClick: () -> Unit, onRemove: () -> Unit) {
    var showDeleteDialog by remember { mutableStateOf(false) }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(Res.string.favorites_removed)) },
            text = { Text(stringResource(Res.string.favorites_delete_confirm)) },
            confirmButton = {
                // 破坏性动作用 error 色与「取消」拉开权重（见 docs/interaction-consistency-audit.md 决策表）
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onRemove()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(stringResource(Res.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clickable { onClick() }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 第一行：来源标签 + 时间 + 删除按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val displayLabel = when (item.source) {
                "github" -> "GitHub"
                "hackernews" -> "Hacker News"
                "producthunt" -> "Product Hunt"
                else -> item.source
            }
            SourceTag(source = item.source, label = displayLabel)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = formatSavedAt(item.savedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
                IconButton(onClick = { showDeleteDialog = true }) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 标题
        Text(
            text = item.title,
            fontSize = 16.sp,
            fontWeight = FontWeight.W500,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        // 描述
        if (!item.description.isNullOrBlank()) {
            Text(
                text = item.description,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // AI 摘要（复用 AiSummaryBox 组件，保持样式一致）
        if (!item.summary.isNullOrBlank()) {
            AiSummaryBox(summary = item.summary)
        }
    }
}

private fun formatSavedAt(timestamp: Long): String {
    val instant = Instant.fromEpochMilliseconds(timestamp)
    val local = instant.toLocalDateTime(TimeZone.currentSystemDefault())
    return "${local.year}/${local.monthNumber}/${local.dayOfMonth}"
}
