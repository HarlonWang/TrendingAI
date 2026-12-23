package whl.trending.ai.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import trendingai.shared.generated.resources.Res
import trendingai.shared.generated.resources.delete_account
import trendingai.shared.generated.resources.delete_account_blocked
import trendingai.shared.generated.resources.delete_account_blocked_demo
import trendingai.shared.generated.resources.delete_account_blocked_sponsorship
import trendingai.shared.generated.resources.delete_account_blocked_subscription
import trendingai.shared.generated.resources.delete_account_confirm
import trendingai.shared.generated.resources.delete_account_learn_more
import trendingai.shared.generated.resources.delete_account_no_email
import trendingai.shared.generated.resources.delete_account_send_code
import trendingai.shared.generated.resources.delete_account_verify_hint
import trendingai.shared.generated.resources.delete_account_warning
import wang.harlon.appsettings.ui.SettingsBottomSheet
import wang.harlon.loginbase.AuthError
import wang.harlon.loginbase.LoginbaseException
import whl.trending.ai.auth.LoginbaseAuthManager
import whl.trending.ai.core.Constants
import whl.trending.ai.core.analytics.AccountDeletionStep
import whl.trending.ai.core.analytics.ActionOutcome
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.track
import whl.trending.ai.core.platform.openUrl
import whl.trending.ai.data.local.globalSettingsManager
import whl.trending.ai.data.model.MeUser
import whl.trending.ai.ui.auth.AuthCodeEntry
import whl.trending.ai.ui.auth.authErrorReason
import whl.trending.ai.ui.auth.authErrorText
import whl.trending.ai.ui.auth.codeMayHaveBeenSent
import whl.trending.ai.ui.auth.resendCooldownSeconds
import whl.trending.ai.ui.subscription.ManageSubscriptionItem

private enum class Step { CONFIRM, CODE }

/** 服务端拒绝注销的原因，与 github-ai-trending-api 的 `src/lib/account.js` 对齐；认不出的给通用提示 */
private const val BLOCKED_SUBSCRIPTION = "active_subscription"
private const val BLOCKED_SPONSORSHIP = "active_sponsorship"
private const val BLOCKED_DEMO = "demo_account"

/** 服务端拒绝注销时的原因，其他错误为 null */
internal fun deletionBlockedReason(e: Throwable): String? =
    (e as? LoginbaseException.Api)?.takeIf { it.error == AuthError.DELETION_BLOCKED }?.let { it.reason.orEmpty() }

/** 注销账号：说明后果 → 发码到账号邮箱 → 输码永久删除。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeleteAccountSheet(
    manager: LoginbaseAuthManager,
    user: MeUser,
    onDeleted: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Step.CONFIRM) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var cooldown by remember { mutableStateOf(0) }
    var maybeSent by remember { mutableStateOf(false) }
    val errorText = authErrorText()
    // 早期的 GitHub 账号没存邮箱，验证码无处可发；用 GitHub 重新登录一次会补上
    val email = user.email?.takeIf { it.isNotBlank() }

    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1000)
            cooldown -= 1
        }
    }

    fun attempt(which: AccountDeletionStep, block: suspend () -> Unit) {
        failure = null
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (which == AccountDeletionStep.CODE_SENT && codeMayHaveBeenSent(e)) {
                    step = Step.CODE
                    maybeSent = true
                } else {
                    failure = e
                    resendCooldownSeconds(e)?.let { cooldown = it }
                }
                track(
                    AppEvent.AccountDeletion(
                        which,
                        ActionOutcome.ERROR,
                        reason = deletionBlockedReason(e)?.ifEmpty { null } ?: authErrorReason(e),
                    ),
                )
            }
            busy = false
        }
    }

    fun send() = attempt(AccountDeletionStep.CODE_SENT) {
        cooldown = manager.client.sendAccountDeletionCode().cooldownSeconds
        track(AppEvent.AccountDeletion(AccountDeletionStep.CODE_SENT, ActionOutcome.OK))
        step = Step.CODE
        code = ""
        maybeSent = false
    }

    // 成功埋点由 manager 记：那时账号标识已摘掉，且面板可能已随登出消失
    fun delete() = attempt(AccountDeletionStep.DELETED) {
        manager.deleteAccount(code, user.userId)
        onDeleted()
    }

    // 请求在途时不许收起：结果没地方显示。只拦 onDismissRequest 不够——点外面时面板会先收起再回调。
    // 回调要 remember：它是 rememberBottomSheetState 的 key，变了会重建状态
    val allowChange = remember { { target: SheetValue -> !busy || target != SheetValue.Hidden } }
    SettingsBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            // 不要半展开：错误提示会把面板撑过半屏，那时按返回只会缩到半展开，要按两次才关得掉
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            confirmValueChange = allowChange,
        ),
        title = stringResource(Res.string.delete_account),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (step) {
                Step.CONFIRM -> {
                    Text(stringResource(Res.string.delete_account_warning), style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = { openUrl(Constants.deleteAccountUrl(globalSettingsManager.uiLanguage())) },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(stringResource(Res.string.delete_account_learn_more))
                    }
                    Text(
                        text = if (email != null) {
                            stringResource(Res.string.delete_account_verify_hint).replace("%s", email)
                        } else {
                            stringResource(Res.string.delete_account_no_email)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // 不像登录那样填满 6 位就提交：删除不可逆，必须亲手点确认
                Step.CODE -> AuthCodeEntry(
                    email = email.orEmpty(),
                    code = code,
                    onCodeChange = { code = it },
                    busy = busy,
                    cooldown = cooldown,
                    onResend = ::send,
                    maybeSent = maybeSent,
                )
            }

            failure?.let { e ->
                val blocked = deletionBlockedReason(e)
                Text(
                    text = when (blocked) {
                        null -> errorText(e)
                        BLOCKED_SUBSCRIPTION -> stringResource(Res.string.delete_account_blocked_subscription)
                        BLOCKED_SPONSORSHIP -> stringResource(Res.string.delete_account_blocked_sponsorship)
                        BLOCKED_DEMO -> stringResource(Res.string.delete_account_blocked_demo)
                        else -> stringResource(Res.string.delete_account_blocked)
                    },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                // 去哪取消、Play 包能不能放链接，都由这一行自己判断。服务端已确认有订阅，
                // 本地 isPro 可能是旧值，故直接传 true 让它去查
                if (blocked == BLOCKED_SUBSCRIPTION) ManageSubscriptionItem(isPro = true)
            }

            Button(
                onClick = { if (step == Step.CONFIRM) send() else delete() },
                enabled = !busy && email != null && (step == Step.CONFIRM || code.length == 6),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) {
                    LoadingIndicator(modifier = Modifier.size(24.dp), color = MaterialTheme.colorScheme.onError)
                } else {
                    Text(
                        stringResource(
                            if (step == Step.CONFIRM) Res.string.delete_account_send_code
                            else Res.string.delete_account_confirm,
                        ),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}
