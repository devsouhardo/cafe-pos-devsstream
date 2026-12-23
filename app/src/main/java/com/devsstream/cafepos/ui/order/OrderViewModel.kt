package com.devsstream.cafepos.ui.order

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devsstream.cafepos.data.catalog.CatalogRepository
import com.devsstream.cafepos.data.catalog.RefreshResult
import com.devsstream.cafepos.data.time.ServerClock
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

/** The order as it was when checkout started. A later catalog or hour does not change it. See D5. */
data class Checkout(val order: PricedOrder, val catalog: Catalog, val startedAt: Long)

@HiltViewModel
class OrderViewModel @Inject constructor(
    private val catalogs: CatalogRepository,
    private val clock: ServerClock,
    private val saved: SavedStateHandle,
) : ViewModel() {

    private val entry = MutableStateFlow(
        saved.get<String>(ENTRY)?.let { Json.decodeFromString<Entry>(it) } ?: Entry(),
    )
    private val refresh = MutableStateFlow<RefreshResult?>(null)
    private val checkout = MutableStateFlow<Checkout?>(null)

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
        refresh()
    }

    fun refresh() {
        refresh.value = null
        viewModelScope.launch { refresh.value = catalogs.refresh() }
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
        val catalog = state.value.catalog ?: return
        val now = clock.now() ?: return
        val cart = checkCart(entry.value, catalog, now)
        if (cart.priced != null && cart.canCheckOut) checkout.value = Checkout(cart.priced, catalog, now)
    }

    /** Leaves the screen on top. Edits that were not saved are dropped. */
    fun back() {
        if (checkout.value != null) {
            checkout.value = null
        } else {
            change { if (draft != null) copy(draft = null) else copy(cartOpen = false) }
        }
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
