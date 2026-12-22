package whl.trending.ai.auth

import kotlinx.coroutines.flow.Flow
import whl.trending.ai.data.local.globalSettingsManager

/** [LoginbaseAuthManager] 要读写的本地账号状态。独立成接口只为单测：本地设置在单测环境初始化不了。 */
interface LocalAccount {
    /**
     * 当前会话是不是游客账号（见 [AuthState.Guest]）。库没有用户档案、分不出来，所以建游客时显式记下。
     * 刻意不用「缓存的邮箱为空」推断：有 GitHub 没邮箱的老账号会被误认成游客，升级后像是掉了登录。
     */
    val isGuest: Flow<Boolean>
    fun currentIsGuest(): Boolean
    fun setGuest(value: Boolean)

    /** 只清账号档案（头像、GitHub 身份与令牌缓存、邮箱、Pro），不动收藏与偏好。 */
    fun clearProfile()

    /** 名下有商店订阅、还没归到登录账号的游客 user_id；null 表示没有待转移的。 */
    fun guestPurchaseOwner(): String?
    fun setGuestPurchaseOwner(userId: String?)
}

internal object SettingsLocalAccount : LocalAccount {
    override val isGuest: Flow<Boolean> get() = globalSettingsManager.isGuestSession
    override fun currentIsGuest() = globalSettingsManager.currentIsGuestSession()
    override fun setGuest(value: Boolean) = globalSettingsManager.setGuestSession(value)

    override fun clearProfile() {
        globalSettingsManager.setUserAvatarUrl(null)
        globalSettingsManager.setGithubIdentity(null, null)
        globalSettingsManager.setUserEmail(null)
        globalSettingsManager.setIsPro(false)
        GithubTokenProvider.shared.clear()
        FollowingProvider.shared.clear()
        OwnRepoEventsProvider.shared.clear()
    }

    override fun guestPurchaseOwner() = globalSettingsManager.currentGuestPurchaseOwner()
    override fun setGuestPurchaseOwner(userId: String?) = globalSettingsManager.setGuestPurchaseOwner(userId)
}
