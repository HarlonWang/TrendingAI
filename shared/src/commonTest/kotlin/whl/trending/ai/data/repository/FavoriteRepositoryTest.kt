package whl.trending.ai.data.repository

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.ObservableSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import whl.trending.ai.data.local.SettingsManager
import whl.trending.ai.data.model.FavoriteItem
import whl.trending.ai.data.model.PendingFavoriteOp
import whl.trending.ai.data.remote.TrendingApi
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 内存版 TrendingApi：记录调用并维护一份「服务端」收藏，键为 source|externalId。 */
private class FakeApi : TrendingApi() {
    val server = LinkedHashMap<String, FavoriteItem>()
    var getCount = 0
    var batchCount = 0
    val puts = mutableListOf<FavoriteItem>()
    val deletes = mutableListOf<Pair<String, String>>()
    var failNextBatch = false
    /** 请求已发出、响应未返回时执行，模拟在途期间登出 */
    var whileInFlight: () -> Unit = {}
    var whileDeleting: () -> Unit = {}

    private fun key(source: String, externalId: String) = "$source|$externalId"

    fun seedServer(vararg items: FavoriteItem) {
        items.forEach { server[key(it.source, it.externalId)] = it }
    }

    override suspend fun fetchFavorites(): List<FavoriteItem> {
        getCount++
        whileInFlight()
        return server.values.toList()
    }

    override suspend fun putFavorite(item: FavoriteItem): Boolean {
        puts += item
        whileInFlight()
        server[key(item.source, item.externalId)] = item
        return true
    }

    override suspend fun deleteFavorite(source: String, externalId: String): Boolean {
        deletes += source to externalId
        server.remove(key(source, externalId))
        whileDeleting()
        return true
    }

    override suspend fun batchPutFavorites(items: List<FavoriteItem>): Boolean {
        if (failNextBatch) { failNextBatch = false; return false }
        batchCount++
        whileInFlight()
        items.forEach { server[key(it.source, it.externalId)] = it }
        return true
    }
}

class FavoriteRepositoryTest {
    private lateinit var settings: SettingsManager
    private lateinit var api: FakeApi

    private fun repo(loggedIn: Boolean = true) =
        FavoriteRepository(settings, api, loggedIn = { loggedIn }, writeDispatcher = Dispatchers.Unconfined)

    private fun gh(name: String, ext: String = name) = FavoriteItem(
        url = "https://github.com/$name",
        title = name,
        source = "github",
        savedAt = 1000,
        externalId = ext,
    )

    @BeforeTest
    fun setup() {
        settings = SettingsManager(MapSettings() as ObservableSettings)
        api = FakeApi()
    }

    @Test
    fun 首次登录合并_本地全部batch上云并用服务端覆盖本地() = runTest {
        settings.replaceFavorites(listOf(gh("a/b"), gh("c/d")))
        api.seedServer(gh("e/f")) // 云端已有的另一条

        repo().sync()

        assertEquals(1, api.batchCount)
        assertTrue(settings.favoritesMerged())
        // 本地被服务端全量覆盖：合并后含云端已有 + 本地上推的三条
        val local = settings.currentFavorites().map { it.externalId }.toSet()
        assertEquals(setOf("a/b", "c/d", "e/f"), local)
    }

    @Test
    fun 首次合并_存量收藏无externalId时github从url回填() = runTest {
        // 存量本地收藏：externalId 为空
        settings.replaceFavorites(listOf(FavoriteItem(url = "https://github.com/foo/bar", title = "foo/bar", source = "github")))

        repo().sync()

        // batch 上推的条目 externalId 已回填为 owner/repo
        assertEquals("foo/bar", api.server.keys.first().removePrefix("github|"))
    }

    @Test
    fun 同步在途时登出_旧响应不写回本地() = runTest {
        for (merged in listOf(true, false)) {
            settings.setFavoritesMerged(merged)
            settings.replaceFavorites(listOf(gh("a/b")))
            val repo = repo()
            api.whileInFlight = { repo.onSignOut() }

            repo.sync()

            assertEquals(emptyList(), settings.currentFavorites(), "merged=$merged")
            assertFalse(settings.favoritesMerged(), "merged=$merged")
        }
    }

    @Test
    fun 排队等锁时登出_轮到后不写回本地_也不上传登出后的匿名收藏() = runTest {
        settings.setFavoritesMerged(true)
        api.seedServer(gh("a/b"))
        val repo = repo()
        // 第一个同步持锁期间：第二个同步排队，随后登出，又以匿名身份收藏了一条
        api.whileInFlight = {
            api.whileInFlight = {}
            launch(start = CoroutineStart.UNDISPATCHED) { repo.sync() }
            repo.onSignOut()
            settings.replaceFavorites(listOf(gh("x/y")))
        }

        repo.sync()
        advanceUntilIdle()

        assertEquals(listOf("x/y"), settings.currentFavorites().map { it.externalId })
        assertEquals(0, api.batchCount)
        assertEquals(1, api.getCount) // 只有登出前已发出的那次
    }

    @Test
    fun 逐条推送时登出_剩余操作不再发送也不写回队列() = runTest {
        settings.setFavoritesMerged(true)
        settings.setPendingFavoriteOps(listOf("a/b", "c/d").map { PendingFavoriteOp("add", gh(it).url, "github", it, gh(it)) })
        val repo = repo()
        api.whileInFlight = { repo.onSignOut() }

        repo.sync()

        assertEquals(listOf("a/b"), api.puts.map { it.externalId })
        assertEquals(emptyList(), settings.getPendingFavoriteOps())
        assertEquals(emptyList(), settings.currentFavorites())
    }

    @Test
    fun batch失败_不置merged也不覆盖本地() = runTest {
        settings.replaceFavorites(listOf(gh("a/b")))
        api.failNextBatch = true

        repo().sync()

        assertFalse(settings.favoritesMerged())
        assertEquals(0, api.getCount) // 未走到 GET
        assertEquals(listOf("a/b"), settings.currentFavorites().map { it.externalId }) // 本地保留
    }

    @Test
    fun 已合并_删除跨设备传播_GET覆盖移除本地条目() = runTest {
        // 已完成首次合并；本地有 X，云端已被别的设备删掉（服务端为空）
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(listOf(gh("a/b")))
        // api.server 为空

        repo().sync()

        assertEquals(0, api.batchCount) // 已合并，不再 batch
        assertTrue(settings.currentFavorites().isEmpty()) // X 被服务端全量覆盖移除
    }

    @Test
    fun 已合并_在途pending的add在GET覆盖时被保留() = runTest {
        settings.setFavoritesMerged(true)
        // 服务端空，但本地有一条尚未 flush 成功的 add op
        settings.setPendingFavoriteOps(
            listOf(PendingFavoriteOp("add", "https://github.com/x/y", "github", "x/y", gh("x/y")))
        )

        repo().sync()

        // GET 返回空，但 pending add 叠加回来，本地仍含 x/y
        assertEquals(listOf("x/y"), settings.currentFavorites().map { it.externalId })
    }

    @Test
    fun 已合并_flush先推增量op再GET() = runTest {
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(listOf(gh("a/b")))
        settings.setPendingFavoriteOps(
            listOf(PendingFavoriteOp("add", "https://github.com/a/b", "github", "a/b", gh("a/b")))
        )

        repo().sync()

        assertEquals(1, api.puts.size) // pending add 被 flush
        assertTrue(settings.getPendingFavoriteOps().isEmpty()) // flush 成功后出队
    }

    @Test
    fun 匿名时sync直接返回不动本地() = runTest {
        settings.replaceFavorites(listOf(gh("a/b")))

        repo(loggedIn = false).sync()

        assertFalse(settings.favoritesMerged())
        assertEquals(0, api.getCount)
        assertEquals(0, api.batchCount)
        assertEquals(listOf("a/b"), settings.currentFavorites().map { it.externalId })
    }

    // 注：add()/remove() 的手势路径会触发 content_action 埋点（eventbase），
    // 在纯 JVM host-test 中未初始化会 NPE，故不在此单测；其本地写入 + 入队逻辑
    // 由上面的「在途 pending 保留」「flush 增量」用例间接覆盖（构造同一 PendingFavoriteOp 形态）。

    // 回归：requestSync 必须在仓库自有 scope 上把同步跑到底（拉取并覆盖本地），
    // 而非绑定调用方（Compose composition）——否则登录后切屏会取消协程、拉取半途中断。
    @Test
    fun requestSync_在独立scope上跑完整拉取覆盖() = runTest {
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(emptyList())
        api.seedServer(gh("a/b"), gh("c/d"))
        val repo = FavoriteRepository(settings, api, loggedIn = { true }, scope = CoroutineScope(StandardTestDispatcher(testScheduler)), writeDispatcher = Dispatchers.Unconfined)

        repo.requestSync()
        advanceUntilIdle()

        assertEquals(setOf("a/b", "c/d"), settings.currentFavorites().map { it.externalId }.toSet())
    }

    @Test
    fun requestSync_匿名时不动本地() = runTest {
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(listOf(gh("x/y")))
        val repo = FavoriteRepository(settings, api, loggedIn = { false }, scope = CoroutineScope(StandardTestDispatcher(testScheduler)), writeDispatcher = Dispatchers.Unconfined)

        repo.requestSync()
        advanceUntilIdle()

        assertEquals(0, api.getCount)
        assertEquals(listOf("x/y"), settings.currentFavorites().map { it.externalId })
    }

    @Test
    fun onSignOut_清空收藏与同步状态() = runTest {
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(listOf(gh("a/b")))
        settings.setPendingFavoriteOps(listOf(PendingFavoriteOp("delete", "u", "github", "a/b", null)))

        repo().onSignOut()

        assertTrue(settings.currentFavorites().isEmpty())
        assertTrue(settings.getPendingFavoriteOps().isEmpty())
        assertFalse(settings.favoritesMerged())
    }

    // ── 退出登录会丢多少条 ───────────────────────────────────────────

    @Test
    fun 未同步条数_首次合并没成功时全部算() = runTest {
        settings.replaceFavorites(listOf(gh("a/b"), gh("c/d")))

        assertEquals(2, settings.currentUnsyncedFavoriteCount())
    }

    @Test
    fun 未同步条数_新增与取消都算_同一条只算一次() = runTest {
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(listOf(gh("a/b"), gh("c/d")))
        settings.setPendingFavoriteOps(
            listOf(
                PendingFavoriteOp("add", gh("c/d").url, "github", "c/d", gh("c/d")),
                PendingFavoriteOp("delete", gh("e/f").url, "github", "e/f", null),
                PendingFavoriteOp("add", gh("e/f").url, "github", "e/f", gh("e/f")),
            )
        )

        assertEquals(2, settings.currentUnsyncedFavoriteCount())
    }

    @Test
    fun 增删立即入队_不等后台协程() = runTest {
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(listOf(gh("a/b")))
        val repo = FavoriteRepository(settings, api, loggedIn = { true }, scope = CoroutineScope(StandardTestDispatcher(testScheduler)), writeDispatcher = Dispatchers.Unconfined)

        repo.add(gh("c/d"))
        repo.remove(gh("a/b").url)
        assertEquals(2, settings.currentUnsyncedFavoriteCount())

        advanceUntilIdle()
        assertEquals(0, settings.currentUnsyncedFavoriteCount())
        assertEquals(listOf("c/d"), api.puts.map { it.externalId })
        assertEquals(listOf("github" to "a/b"), api.deletes)
    }

    @Test
    fun 删除在途时重新收藏再删除_最终仍是已删除() = runTest {
        settings.setFavoritesMerged(true)
        settings.replaceFavorites(listOf(gh("a/b")))
        api.seedServer(gh("a/b"))
        val repo = FavoriteRepository(settings, api, loggedIn = { true }, scope = CoroutineScope(StandardTestDispatcher(testScheduler)), writeDispatcher = Dispatchers.Unconfined)
        api.whileDeleting = {
            api.whileDeleting = {}
            repo.add(gh("a/b"))
            repo.remove(gh("a/b").url)
        }

        repo.remove(gh("a/b").url)
        advanceUntilIdle()
        repo.sync()

        assertTrue(api.server.isEmpty())
        assertTrue(settings.currentFavorites().isEmpty())
        assertEquals(0, settings.currentUnsyncedFavoriteCount())
    }

    @Test
    fun 首次合并请求期间的增删不丢() = runTest {
        settings.replaceFavorites(listOf(gh("a/b"), gh("c/d")))
        val repo = repo()
        api.whileInFlight = {
            api.whileInFlight = {}
            repo.add(gh("e/f"))
            repo.remove(gh("a/b").url)
        }

        repo.sync()

        val expected = setOf("c/d", "e/f")
        assertEquals(expected, settings.currentFavorites().map { it.externalId }.toSet())
        assertEquals(expected, api.server.values.map { it.externalId }.toSet())
        assertEquals(0, settings.currentUnsyncedFavoriteCount())
    }

    // 登出先清本地、再等服务端吊销，这期间 loggedIn 仍为 true
    @Test
    fun requestSync_发起后随即登出_不把旧账号的收藏写回() = runTest {
        settings.setFavoritesMerged(true)
        api.seedServer(gh("a/b"))
        val repo = FavoriteRepository(settings, api, loggedIn = { true }, scope = CoroutineScope(StandardTestDispatcher(testScheduler)), writeDispatcher = Dispatchers.Unconfined)

        repo.requestSync()
        repo.onSignOut()
        advanceUntilIdle()

        assertTrue(settings.currentFavorites().isEmpty())
        assertFalse(settings.favoritesMerged())
    }

    @Test
    fun 未同步条数_同步成功后流里归零() = runTest {
        settings.replaceFavorites(listOf(gh("a/b")))
        val seen = mutableListOf<Int>()
        backgroundScope.launch(Dispatchers.Unconfined) { settings.unsyncedFavoriteCount.collect { seen += it } }
        assertEquals(1, seen.last())

        repo().sync()

        assertEquals(0, seen.last())
    }
}
