package whl.trending.ai.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import whl.trending.ai.data.remote.GithubTokenApi
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class GithubTokenProviderTest {

    @Test
    fun `取令牌途中登出——迟到的令牌不返回也不进缓存`() = runTest {
        val first = CompletableDeferred<String?>()
        val answers = ArrayDeque(listOf(first, CompletableDeferred("next-user")))
        val provider = GithubTokenProvider(object : GithubTokenApi() {
            override suspend fun fetchGithubToken(): String? = answers.removeFirst().await()
        })

        val inFlight = async { provider.lookup() }
        runCurrent()
        provider.clear()
        first.complete("previous-user")

        assertEquals(GithubTokenLookup.Failed, inFlight.await())
        assertEquals(GithubTokenLookup.Available("next-user"), provider.lookup())
    }
}
