package com.devsstream.cafepos.data.api

import com.devsstream.cafepos.data.time.ServerClock

/** Updates [clock] from every reply of [api], so callers do not have to remember to. */
class ClockUpdatingApi(private val api: CafeApi, private val clock: ServerClock) : CafeApi {

    override suspend fun getCatalog(): CatalogResponse =
        api.getCatalog().also { clock.update(it.serverTime) }

    override suspend fun postOrder(order: OrderRequest): OrderResponse =
        api.postOrder(order).also { clock.update(it.serverTime) }
}
