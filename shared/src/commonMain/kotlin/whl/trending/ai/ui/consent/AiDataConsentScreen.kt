package whl.trending.ai.ui.consent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import trendingai.shared.generated.resources.Res
import trendingai.shared.generated.resources.back
import trendingai.shared.generated.resources.consent_agree
import trendingai.shared.generated.resources.consent_decline_note
import trendingai.shared.generated.resources.consent_intro
import trendingai.shared.generated.resources.consent_title
import trendingai.shared.generated.resources.consent_use_body
import trendingai.shared.generated.resources.consent_use_title
import trendingai.shared.generated.resources.consent_what_body
import trendingai.shared.generated.resources.consent_what_title
import trendingai.shared.generated.resources.consent_who_body
import trendingai.shared.generated.resources.consent_who_title
import trendingai.shared.generated.resources.privacy_policy
import whl.trending.ai.core.Constants
import whl.trending.ai.core.platform.openUrl
import whl.trending.ai.ui.common.TrendingTopAppBar

/**
 * iOS 首次进 chat 前的 AI 数据共享同意页（App Store 5.1.2(i)）：写明发什么、发给谁、作何用。点同意前不渲染 chat，
 * 也就发不出任何消息；只写在隐私政策里不满足审核要求。文案须与官网隐私政策「数据共享」一节一致，
 * 增减服务商或用途变了，同步改文案并递增 `AI_DATA_CONSENT_VERSION` 重新征求同意。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiDataConsentScreen(onAgree: () -> Unit, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TrendingTopAppBar(
                title = { Text(stringResource(Res.string.consent_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            ) {
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(Res.string.consent_intro),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ConsentItem(stringResource(Res.string.consent_what_title), stringResource(Res.string.consent_what_body))
                ConsentItem(stringResource(Res.string.consent_who_title), stringResource(Res.string.consent_who_body))
                ConsentItem(stringResource(Res.string.consent_use_title), stringResource(Res.string.consent_use_body))
                Spacer(Modifier.height(8.dp))
                // 去掉 TextButton 自带的水平内边距，让链接与正文左对齐
                TextButton(onClick = { openUrl(Constants.PRIVACY_POLICY_URL) }, contentPadding = PaddingValues(0.dp)) {
                    Text(stringResource(Res.string.privacy_policy))
                }
                Spacer(Modifier.height(16.dp))
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Button(onClick = onAgree, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.consent_agree))
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(Res.string.consent_decline_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ConsentItem(title: String, body: String) {
    Spacer(Modifier.height(24.dp))
    Text(title, style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
