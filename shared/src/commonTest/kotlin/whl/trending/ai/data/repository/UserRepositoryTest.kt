package whl.trending.ai.data.repository

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.ObservableSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import whl.trending.ai.core.billing.StoreBillingHolder
import whl.trending.ai.data.local.SettingsManager
import whl.trending.ai.data.model.MeResponse
import whl.trending.ai.data.model.MeUser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UserRepositoryTest {
    private val settings = SettingsManager(MapSettings() as ObservableSettings)

    private fun repo(whileInFlight: () -> Unit = {}) = object : UserRepository(settings = { settings }, writeDispatcher = Dispatchers.Unconfined) {
        override suspend fun fetchMeResponse(fresh: Boolean): MeResponse {
            whileInFlight()
            return MeResponse(user = MeUser(userId = "u-1", avatarUrl = "https://x/a.png"), pro = true)
        }
    }

    @Test
    fun 正常同步会缓存资料() = runTest {
        assertNotNull(repo().syncMe())
        assertEquals("https://x/a.png", settings.userAvatarUrl.first())
    }

    @Test
    fun 同步在途时登出_旧响应不落盘() = runTest {
        assertNull(repo { StoreBillingHolder.invalidateSession() }.syncMe())
        assertNull(settings.userAvatarUrl.first())
        assertEquals(false, settings.currentIsPro())
    }
}
