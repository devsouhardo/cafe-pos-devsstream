package com.devsstream.cafepos.ui.order

import android.database.SQLException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devsstream.cafepos.data.catalog.CatalogRepository
import com.devsstream.cafepos.data.catalog.RefreshResult
import com.devsstream.cafepos.data.order.OrderRepository
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.PaymentEntity
import com.devsstream.cafepos.data.order.hasOnlyDeclines
import com.devsstream.cafepos.data.order.isCovered
import com.devsstream.cafepos.data.order.isUnresolved
import com.devsstream.cafepos.data.order.newOrder
import com.devsstream.cafepos.data.order.receiptNumber
import com.devsstream.cafepos.data.terminal.CardTerminal
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.CardResult
import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.PricedOrder
import com.devsstream.cafepos.domain.Product
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.Violation
import com.devsstream.cafepos.domain.priceOrder
import com.devsstream.cafepos.domain.validate
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [productName] is kept so that the line can still be named after its product leaves the menu. */
@Serializable
data class CartLine(val id: Int, val productName: String, val line: OrderLine)

/** What the cashier has entered. Everything else is worked out from this, the catalog and the time. */
@Serializable
private data class Entry(
    val lines: List<CartLine> = emptyList(),
    val coupon: String? = null,
    /** The line in the editor. It replaces the cart line with the same id, or else is added. */
    val draft: CartLine? = null,
    val cartOpen: Boolean = false,
)

data class OrderState(
    /** Null until the first catalog has ever loaded. */
    val catalog: Catalog? = null,
    /** Null while a refresh is running. */
    val refresh: RefreshResult? = null,
    val cart: CartState = CartState(),
    val cartOpen: Boolean = false,
    val editor: EditorState? = null,
    val checkout: Checkout? = null,
)

data class EditorState(
    val draft: CartLine,
    val isNew: Boolean,
    /** Null when the product has left the menu. */
    val product: Product?,
    val violations: List<Violation>,
) {
    val canSave get() = product != null && violations.isEmpty()
}

data class CartState(
    val lines: List<CheckedLine> = emptyList(),
    val coupon: String? = null,
    val timeKnown: Boolean = false,
    /** Null when a line cannot be sold or the server time is not known. Its lines match [lines]. */
    val priced: PricedOrder? = null,
) {
    val canCheckOut get() = lines.isNotEmpty() && priced != null
}

data class CheckedLine(val cartLine: CartLine, val onMenu: Boolean, val violations: List<Violation>) {
    val canBeSold get() = onMenu && violations.isEmpty()
}

/** [sale] keeps the prices from when checkout started. A later catalog or hour does not change it. See D5. */
data class Checkout(
    val sale: OrderWithDetails,
    /** A payment is being taken or saved. Nothing else can be started. */
    val working: Boolean = false,
    /** The last step could not be saved. */
    val saveFailed: Boolean = false,
) {
    val isPaid get() = sale.order.receiptNumber != null

    /** Approved, but it gets its date and receipt only when server time is known. See D3. */
    val needsTime get() = !isPaid && sale.isCovered

    val unresolvedCard: PaymentEntity? get() = sale.payments.find { it.isUnresolved }

    /** Not once a card payment was approved or may still be, because it cannot be refunded. */
    val canLeave get() = !working && (isPaid || sale.hasOnlyDeclines)
}

@HiltViewModel
class OrderViewModel @Inject constructor(
    private val catalogs: CatalogRepository,
    private val clock: ServerClock,
    private val orders: OrderRepository,
    private val terminal: CardTerminal,
    private val saved: SavedStateHandle,
) : ViewModel() {

    private val entry = MutableStateFlow(
        saved.get<String>(ENTRY)?.let { Json.decodeFromString<Entry>(it) } ?: Entry(),
    )
    private val refresh = MutableStateFlow<RefreshResult?>(null)
    private val checkout = MutableStateFlow<Checkout?>(null)

    /** Until storage was searched for an interrupted payment, no other checkout may start. */
    private var resuming = true

    /** Keeps an open cart right when happy hour starts or ends, or a coupon expires. */
    private val time = flow {
        while (true) {
            emit(clock.now())
            delay(1_000)
        }
    }

    val state: StateFlow<OrderState> =
        combine(catalogs.catalog, refresh, entry, checkout, time) { catalog, refresh, entry, checkout, now ->
            if (catalog == null) {
                OrderState(refresh = refresh)
            } else {
                OrderState(
                    catalog = catalog,
                    refresh = refresh,
                    cart = checkCart(entry, catalog, now),
                    cartOpen = entry.cartOpen,
                    editor = entry.draft?.let { checkDraft(it, entry, catalog) },
                    checkout = checkout,
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OrderState())

    init {
        resume()
        refresh()
    }

    /** Reopens an order whose payment was interrupted. Asks about its card, but never charges it. */
    private fun resume() {
        resuming = true
        viewModelScope.launch {
            val sale = orders.resume(saved[OPEN_ORDER])
            saved[OPEN_ORDER] = sale?.order?.clientOrderId
            checkout.value = sale?.let { Checkout(it) }
            resuming = false
            when {
                sale == null -> Unit
                // It was paid after the cart was last saved, so the saved cart is this order's.
                sale.order.receiptNumber != null -> change { Entry() }
                sale.isCovered -> finish()
                else -> checkCard()
            }
        }
    }

    fun refresh() {
        refresh.value = null
        viewModelScope.launch {
            refresh.value = catalogs.refresh()
            // The reply may have brought the server time that an approved order was waiting for.
            finish()
        }
    }

    fun addProduct(product: Product) = change {
        val id = (lines.maxOfOrNull { it.id } ?: 0) + 1
        copy(draft = CartLine(id, product.name, OrderLine(product.id, Selection(), quantity = 1)))
    }

    fun editLine(id: Int) = change { copy(draft = lines.find { it.id == id }) }

    fun chooseSize(sizeId: String) = changeDraft { it.copy(selection = it.selection.copy(sizeId = sizeId)) }

    fun setOption(optionId: String, units: Int) = changeDraft {
        val options = it.selection.options
        it.copy(
            selection = it.selection.copy(
                options = if (units > 0) options + (optionId to units) else options - optionId,
            ),
        )
    }

    fun setDraftQuantity(quantity: Int) = changeDraft { it.copy(quantity = quantity.coerceAtLeast(1)) }

    /** Clears choices that a new catalog no longer offers, because the editor has no control for them. */
    fun removeUnavailable() {
        val catalog = state.value.catalog ?: return
        val product = state.value.editor?.product ?: return
        changeDraft { it.copy(selection = it.selection.availableFor(product, catalog)) }
    }

    fun saveDraft() {
        val catalog = state.value.catalog ?: return
        change {
            val editor = draft?.let { checkDraft(it, this, catalog) }
            if (editor?.product == null || !editor.canSave) return@change this
            val line = editor.draft.copy(productName = editor.product.name)
            copy(
                lines = if (editor.isNew) lines + line else lines.map { if (it.id == line.id) line else it },
                draft = null,
            )
        }
    }

    fun setLineQuantity(id: Int, quantity: Int) = change {
        val units = quantity.coerceAtLeast(1)
        copy(lines = lines.map { if (it.id == id) it.copy(line = it.line.copy(quantity = units)) else it })
    }

    fun removeLine(id: Int) = change { copy(lines = lines.filter { it.id != id }) }

    fun applyCoupon(code: String) = change { copy(coupon = code.trim().ifEmpty { null }) }

    fun removeCoupon() = change { copy(coupon = null) }

    fun openCart() = change { copy(cartOpen = true) }

    /** Prices the order once more, so that the whole of it belongs to the moment checkout started. */
    fun startCheckout() {
        if (resuming || checkout.value != null) return
        val catalog = state.value.catalog ?: return
        val now = clock.now() ?: return
        val cart = checkCart(entry.value, catalog, now)
        if (cart.priced != null && cart.canCheckOut) {
            val sale = newOrder(cart.priced, catalog.version, now)
            saved[OPEN_ORDER] = sale.order.clientOrderId
            checkout.value = Checkout(sale)
        }
    }

    fun payCash(tendered: Long) = pay { sale -> orders.payCash(sale, tendered) }

    /** Charges only after the attempt is on disk, and once per tap. */
    fun payCard(amount: Long) = pay { sale ->
        val payment = orders.startCard(sale, amount) ?: return@pay null
        // From here on the card is unresolved, also when saving the result fails.
        checkout.value = checkout.value?.copy(sale = sale.copy(payments = sale.payments + payment))
        val ref = checkNotNull(payment.cardRef)
        orders.settleCard(ref, terminal.charge(amount, ref))
    }

    /** Asks the terminal again about the unresolved card. Never charges. */
    fun checkCard() = settleUnresolved { terminal.status(it) }

    /** For when the app cannot find out, but the cashier can read the result on the terminal. */
    fun recordCard(approved: Boolean) = settleUnresolved {
        if (approved) CardResult.Approved(authCode = null) else CardResult.Declined(reason = null)
    }

    private fun settleUnresolved(result: (cardRef: String) -> CardResult) {
        val ref = checkout.value?.unresolvedCard?.cardRef ?: return
        pay { orders.settleCard(ref, result(ref)) }
    }

    /** Gives an approved order its receipt once server time is known. */
    private fun finish() {
        if (checkout.value?.needsTime != true || clock.now() == null) return
        pay { sale -> orders.finish(sale.order.clientOrderId) }
    }

    /** Runs one payment step at a time. [step] returns the saved order, or null when nothing was saved. */
    private fun pay(step: suspend (OrderWithDetails) -> OrderWithDetails?) {
        val before = checkout.value ?: return
        if (before.working || before.isPaid) return
        checkout.value = before.copy(working = true, saveFailed = false)
        viewModelScope.launch {
            val saved = try {
                step(before.sale)
            } catch (_: SQLException) {
                null
            }
            checkout.value = checkout.value?.let {
                Checkout(sale = saved ?: it.sale, saveFailed = saved == null)
            }
            // The next order starts with an empty cart, even if the app closes on the receipt.
            if (checkout.value?.isPaid == true) change { Entry() }
        }
    }

    /** Leaves the screen on top. Edits that were not saved are dropped. */
    fun back() {
        val open = checkout.value
        when {
            open == null -> change { if (draft != null) copy(draft = null) else copy(cartOpen = false) }
            !open.canLeave -> Unit
            open.isPaid || open.sale.payments.isEmpty() -> close()
            else -> cancel(open)
        }
    }

    private fun cancel(open: Checkout) {
        checkout.value = open.copy(working = true, saveFailed = false)
        viewModelScope.launch {
            val cancelled = try {
                orders.cancel(open.sale)
            } catch (_: SQLException) {
                false
            }
            if (cancelled) close() else checkout.value = open.copy(saveFailed = true)
        }
    }

    /** Then opens the next interrupted order, if there is one. */
    private fun close() {
        checkout.value = null
        saved[OPEN_ORDER] = null
        resume()
    }

    private fun changeDraft(edit: (OrderLine) -> OrderLine) =
        change { copy(draft = draft?.let { it.copy(line = edit(it.line)) }) }

    /** Saved at once, so that rotation and process death lose nothing. */
    private fun change(edit: Entry.() -> Entry) {
        entry.value = entry.value.edit()
        saved[ENTRY] = Json.encodeToString(entry.value)
    }

    private companion object {
        const val ENTRY = "entry"

        /** The client id of the order in checkout or on the receipt. */
        const val OPEN_ORDER = "openOrder"
    }
}

internal fun Selection.availableFor(product: Product, catalog: Catalog): Selection {
    val offered = catalog.modifierGroups.filter { it.id in product.modifierGroupIds }
        .flatMap { group -> group.options.map { it.id } }
    return Selection(
        sizeId = sizeId.takeIf { id -> product.sizes.any { it.id == id } },
        options = options.filterKeys { it in offered },
    )
}

private fun checkDraft(draft: CartLine, entry: Entry, catalog: Catalog): EditorState {
    val product = catalog.products.find { it.id == draft.line.productId }
    return EditorState(
        draft = draft,
        isNew = entry.lines.none { it.id == draft.id },
        product = product,
        violations = product?.let { validate(draft.line.selection, it, catalog) }.orEmpty(),
    )
}

private fun checkCart(entry: Entry, catalog: Catalog, now: Long?): CartState {
    val lines = entry.lines.map { cartLine ->
        val product = catalog.products.find { it.id == cartLine.line.productId }
        CheckedLine(
            cartLine = cartLine,
            onMenu = product != null,
            violations = product?.let { validate(cartLine.line.selection, it, catalog) }.orEmpty(),
        )
    }
    return CartState(
        lines = lines,
        coupon = entry.coupon,
        timeKnown = now != null,
        priced = if (now != null && lines.all { it.canBeSold }) {
            priceOrder(entry.lines.map { it.line }, catalog, entry.coupon, now)
        } else {
            null
        },
    )
}
