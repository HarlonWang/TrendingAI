package whl.trending.ai.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import trendingai.shared.generated.resources.Res
import trendingai.shared.generated.resources.login_code_expired
import trendingai.shared.generated.resources.login_code_hint
import trendingai.shared.generated.resources.login_code_invalid
import trendingai.shared.generated.resources.login_code_sent_to
import trendingai.shared.generated.resources.login_code_spam_hint
import trendingai.shared.generated.resources.login_email_invalid
import trendingai.shared.generated.resources.login_generic_error
import trendingai.shared.generated.resources.login_resend
import trendingai.shared.generated.resources.login_resend_in
import trendingai.shared.generated.resources.login_too_many_attempts
import trendingai.shared.generated.resources.login_too_many_requests
import trendingai.shared.generated.resources.login_too_many_requests_minutes
import wang.harlon.loginbase.AuthError
import wang.harlon.loginbase.LoginbaseException

// 邮箱验证码这一步的公共部分，登录面板与注销面板共用

/** 「已发送至 … + 6 位输入框 + 重发」。填满后做什么由调用方在 [onCodeChange] 里决定。 */
@Composable
internal fun AuthCodeEntry(
    email: String,
    code: String,
    onCodeChange: (String) -> Unit,
    busy: Boolean,
    cooldown: Int,
    onResend: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(Res.string.login_code_sent_to).replace("%s", email),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(Res.string.login_code_spam_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedTextField(
        value = code,
        onValueChange = { input -> onCodeChange(input.filter { it.isDigit() }.take(6)) },
        label = { Text(stringResource(Res.string.login_code_hint)) },
        singleLine = true,
        enabled = !busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(
        onClick = onResend,
        enabled = !busy && cooldown == 0,
    ) {
        Text(
            if (cooldown > 0) {
                stringResource(Res.string.login_resend_in).replace("%d", cooldown.toString())
            } else {
                stringResource(Res.string.login_resend)
            }
        )
    }
}

/** 把 loginbase 的错误翻成给用户看的文案。 */
@Composable
internal fun authErrorText(): (Throwable) -> String {
    val genericError = stringResource(Res.string.login_generic_error)
    val emailInvalid = stringResource(Res.string.login_email_invalid)
    val codeInvalid = stringResource(Res.string.login_code_invalid)
    val codeExpired = stringResource(Res.string.login_code_expired)
    val tooManyAttempts = stringResource(Res.string.login_too_many_attempts)
    val tooManyRequestsTemplate = stringResource(Res.string.login_too_many_requests)
    val tooManyRequestsMinutesTemplate = stringResource(Res.string.login_too_many_requests_minutes)
    return { e ->
        when {
            e !is LoginbaseException.Api -> genericError
            e.error == AuthError.INVALID_EMAIL -> emailInvalid
            e.error == AuthError.INVALID_CODE -> codeInvalid
            e.error == AuthError.CODE_EXPIRED -> codeExpired
            e.error == AuthError.TOO_MANY_ATTEMPTS -> tooManyAttempts
            e.error == AuthError.TOO_MANY_REQUESTS -> {
                // 向上取整：宁可让用户多等几秒，也不能按提示重试时窗口还差几秒没过
                val secs = e.retryAfterSeconds ?: 60
                if (secs >= 60) tooManyRequestsMinutesTemplate.replace("%d", ((secs + 59) / 60).toString())
                else tooManyRequestsTemplate.replace("%d", secs.toString())
            }
            else -> genericError
        }
    }
}

/** 埋点归因**不能**复用 [authErrorText] 的返回值：那是本地化文案，进了 props 就是多语言高基数脏值。 */
internal fun authErrorReason(e: Throwable): String = when (e) {
    is LoginbaseException.Api -> e.rawError
    is LoginbaseException.Network -> "network"
    is LoginbaseException.MalformedResponse -> "malformed_response"
    else -> "unknown"
}
