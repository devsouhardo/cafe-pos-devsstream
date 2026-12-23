package com.devsstream.cafepos.data.fake

import com.devsstream.cafepos.data.api.CafeApi
import com.devsstream.cafepos.data.api.CatalogResponse
import com.devsstream.cafepos.data.api.HttpException
import com.devsstream.cafepos.data.api.OrderRequest
import com.devsstream.cafepos.data.api.OrderResponse
import java.io.IOException
import kotlin.random.Random
import kotlin.random.nextLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class FakeOutcome {
    SUCCESS,

    /** The request never reaches the server, so nothing is saved. */
    IO_EXCEPTION,

    /** The order is saved, but the client gets an error. The catalog call never does this. */
    HTTP_500_AFTER_SAVE,
}

/** [callsLeft] is null when the outcome stays until it is changed. */
data class ForcedOutcome(val outcome: FakeOutcome, val callsLeft: Int?)

/**
 * The Appendix C server, kept in memory: its orders and hooks last as long as the app process.
 * Tests and the debug test controls use the same hooks.
 */
class FakeCafeApi(
    private val clock: FakeServerClock,
    private val random: Random = Random.Default,
) : CafeApi {

    private val savedOrders = LinkedHashMap<String, OrderRequest>()

    /** What the server has saved, in the order it arrived. */
    val orders: List<OrderRequest> get() = synchronized(savedOrders) { savedOrders.values.toList() }

    private val _catalogVersion = MutableStateFlow(1)
    val catalogVersion: StateFlow<Int> = _catalogVersion.asStateFlow()

    private val _forced = MutableStateFlow<ForcedOutcome?>(null)

    /** Null while failures are random. */
    val forced: StateFlow<ForcedOutcome?> = _forced.asStateFlow()

    fun useCatalogVersion(version: Int) {
        require(version in FAKE_CATALOG_VERSIONS) { "There is no catalog version $version" }
        _catalogVersion.value = version
    }

    /**
     * Gives the next [calls] calls this [outcome], then goes back to random failures. Null means
     * every call. Catalog calls succeed during [FakeOutcome.HTTP_500_AFTER_SAVE] and do not count.
     */
    fun force(outcome: FakeOutcome, calls: Int? = null) {
        require(calls == null || calls > 0) { "calls must be positive" }
        _forced.value = ForcedOutcome(outcome, calls)
    }

    fun useRandomFailures() {
        _forced.value = null
    }

    override suspend fun getCatalog(): CatalogResponse =
        call(nextOutcome(isPost = false)) {
            CatalogResponse(clock.now(), fakeCatalog(catalogVersion.value))
        }

    override suspend fun postOrder(order: OrderRequest): OrderResponse {
        val outcome = nextOutcome(isPost = true)
        val response = call(outcome) {
            val duplicate = synchronized(savedOrders) {
                val known = order.clientOrderId in savedOrders
                if (!known) savedOrders[order.clientOrderId] = order
                known
            }
            // Made from the client id, not a counter: a counter would restart with the process and
            // give a new order a number that the app has already stored for another one.
            OrderResponse("S-${order.clientOrderId}", clock.now(), duplicate)
        }
        if (outcome == FakeOutcome.HTTP_500_AFTER_SAVE) throw HttpException(500)
        return response
    }

    /** [handle] runs halfway, so a caller cancelled after that has lost the reply to a saved order. */
    private suspend fun <T> call(outcome: FakeOutcome, handle: () -> T): T {
        val latency = random.nextLong(300L..2_000L)
        delay(latency / 2)
        val reply = if (outcome == FakeOutcome.IO_EXCEPTION) null else handle()
        delay(latency - latency / 2)
        return reply ?: throw IOException("Simulated network failure")
    }

    @Synchronized
    private fun nextOutcome(isPost: Boolean): FakeOutcome {
        val forced = _forced.value ?: return randomOutcome(isPost)
        if (forced.outcome == FakeOutcome.HTTP_500_AFTER_SAVE && !isPost) return FakeOutcome.SUCCESS

        if (forced.callsLeft != null) {
            val left = forced.copy(callsLeft = forced.callsLeft - 1).takeIf { it.callsLeft != 0 }
            // Does nothing if the hooks changed the outcome in the meantime.
            _forced.compareAndSet(forced, left)
        }
        return forced.outcome
    }

    private fun randomOutcome(isPost: Boolean): FakeOutcome {
        val roll = random.nextInt(100)
        return when {
            roll < 20 -> FakeOutcome.IO_EXCEPTION
            roll < 30 && isPost -> FakeOutcome.HTTP_500_AFTER_SAVE
            else -> FakeOutcome.SUCCESS
        }
    }
}
