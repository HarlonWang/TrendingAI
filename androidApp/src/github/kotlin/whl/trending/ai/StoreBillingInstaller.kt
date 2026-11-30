package whl.trending.ai

import android.app.Application

/** 本渠道不走商店结算（订阅外跳 Paddle）：Play 结算库只进 play flavor，见 shared 的 `core/billing/StoreBilling.kt`。 */
@Suppress("UNUSED_PARAMETER")
fun installStoreBilling(app: Application) = Unit
