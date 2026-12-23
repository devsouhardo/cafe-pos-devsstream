package com.devsstream.cafepos.ui.order

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.devsstream.cafepos.R
import com.devsstream.cafepos.data.catalog.RefreshResult
import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.CouponProblem
import com.devsstream.cafepos.domain.PricedLine
import com.devsstream.cafepos.domain.PricedOrder
import com.devsstream.cafepos.domain.Promotion
import com.devsstream.cafepos.ui.formatBdt
import java.math.BigDecimal

@Composable
internal fun CartScreen(
    cart: CartState,
    catalog: Catalog,
    refresh: RefreshResult?,
    viewModel: OrderViewModel,
) = Page(
    title = stringResource(R.string.cart),
    onBack = viewModel::back,
    bottomBar = {
        Surface(tonalElevation = 3.dp) {
            Button(
                viewModel::startCheckout,
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                enabled = cart.canCheckOut,
            ) { Text(stringResource(R.string.checkout)) }
        }
    },
) { padding ->
    Column(
        Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        if (cart.lines.isEmpty()) {
            Text(stringResource(R.string.cart_empty))
            return@Column
        }
        cart.lines.forEachIndexed { index, line ->
            key(line.cartLine.id) {
                EditableLine(line, cart.priced?.lines?.get(index), viewModel)
                HorizontalDivider()
            }
        }
        Coupon(cart, catalog, viewModel)
        when {
            cart.priced != null -> Breakdown(cart.priced, catalog)
            cart.lines.any { !it.canBeSold } -> Problem(stringResource(R.string.cart_needs_changes))
        }
        if (!cart.timeKnown) {
            Problem(stringResource(R.string.time_unknown))
            RefreshButton(refresh, viewModel::refresh)
        }
    }
}

@Composable
private fun EditableLine(line: CheckedLine, price: PricedLine?, viewModel: OrderViewModel) = Column {
    val cartLine = line.cartLine
    if (price != null) {
        LineSummary(price)
    } else {
        Text(cartLine.productName, style = MaterialTheme.typography.titleMedium)
    }
    if (!line.onMenu) Problem(stringResource(R.string.product_gone, cartLine.productName))
    line.violations.forEach { Problem(it.message) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Stepper(
            name = cartLine.productName,
            value = cartLine.line.quantity,
            onChange = { viewModel.setLineQuantity(cartLine.id, it) },
            min = 1,
        )
        Row(Modifier.weight(1f), Arrangement.End) {
            if (line.onMenu) {
                LineButton(R.string.edit, cartLine) { viewModel.editLine(cartLine.id) }
            }
            LineButton(R.string.remove, cartLine) { viewModel.removeLine(cartLine.id) }
        }
    }
}

/** Every line has the same buttons, so a screen reader also hears which line it is on. */
@Composable
private fun LineButton(label: Int, cartLine: CartLine, onClick: () -> Unit) {
    val text = stringResource(label)
    val description = stringResource(R.string.line_action, text, cartLine.productName)
    TextButton(onClick, Modifier.semantics { contentDescription = description }) { Text(text) }
}

/** What was picked, and its price before promotions. */
@Composable
private fun LineSummary(line: PricedLine) = LineSummary(
    name = line.product.name,
    size = line.size?.name,
    options = line.options.map { it.option.name to it.quantity },
    quantity = line.quantity,
    unitPrice = line.unitPrice,
    lineTotal = line.lineTotal,
)

@Composable
internal fun LineSummary(
    name: String,
    size: String?,
    options: List<Pair<String, Int>>,
    quantity: Int,
    unitPrice: Long,
    lineTotal: Long,
) = Column {
    AmountRow(name, formatBdt(lineTotal), MaterialTheme.typography.titleMedium)
    val choices = listOfNotNull(size) + options.map { (option, units) ->
        if (units == 1) option else stringResource(R.string.option_quantity, option, units)
    }
    if (choices.isNotEmpty()) Text(choices.joinToString())
    Text(stringResource(R.string.line_price, quantity, formatBdt(unitPrice)))
}

@Composable
private fun Coupon(cart: CartState, catalog: Catalog, viewModel: OrderViewModel) {
    if (cart.coupon == null) {
        var code by rememberSaveable { mutableStateOf("") }
        val apply = { viewModel.applyCoupon(code) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.coupon)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { apply() }),
            )
            Button(apply, enabled = code.isNotBlank()) { Text(stringResource(R.string.apply)) }
        }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val order = cart.priced
        val problem = order?.couponProblem
        val message = when {
            // Not checked yet, because the order has no price.
            order == null -> R.string.coupon_discount
            problem == CouponProblem.EXPIRED -> R.string.coupon_expired
            problem == CouponProblem.UNKNOWN -> R.string.coupon_unknown
            catalog.promotions.any { it is Promotion.Coupon && it.id == order.orderDiscountId } ->
                R.string.coupon_applied
            else -> R.string.coupon_not_best
        }
        Text(
            stringResource(message, cart.coupon),
            Modifier.weight(1f),
            color = if (problem == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
        TextButton(viewModel::removeCoupon) { Text(stringResource(R.string.remove)) }
    }
}

/** Every step from the line totals to the payable. [catalog] must be the one [order] was priced with. */
@Composable
private fun Breakdown(order: PricedOrder, catalog: Catalog) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    AmountRow(
        withIds(R.string.cheapest_free, catalog.promotions.filterIsInstance<Promotion.CheapestFree>()),
        minus(order.cheapestFreeDiscount),
    )
    AmountRow(
        withIds(R.string.happy_hour, catalog.promotions.filterIsInstance<Promotion.HappyHour>()),
        minus(order.happyHourDiscount),
    )
    AmountRow(stringResource(R.string.subtotal), formatBdt(order.subtotal))
    AmountRow(orderDiscountLabel(order, catalog), minus(order.orderDiscount))
    val vatPercent = BigDecimal.valueOf(catalog.vatBasisPoints.toLong(), 2).stripTrailingZeros().toPlainString()
    AmountRow(stringResource(R.string.vat, vatPercent), formatBdt(order.vat))
    AmountRow(stringResource(R.string.payable), formatBdt(order.payable), MaterialTheme.typography.titleLarge)
}

@Composable
private fun orderDiscountLabel(order: PricedOrder, catalog: Catalog): String {
    val winner = catalog.promotions.find { it.id == order.orderDiscountId }
    val name = when (winner) {
        is Promotion.Coupon -> stringResource(R.string.coupon_discount, winner.code)
        is Promotion.Threshold -> stringResource(R.string.threshold_discount, formatBdt(winner.minSubtotal))
        else -> return stringResource(R.string.no_order_discount)
    }
    return stringResource(R.string.with_ids, name, winner.id)
}

/** The ids tell the cashier which promotions of the catalog the amount belongs to. */
@Composable
private fun withIds(label: Int, promotions: List<Promotion>): String =
    if (promotions.isEmpty()) {
        stringResource(label)
    } else {
        stringResource(R.string.with_ids, stringResource(label), promotions.joinToString { it.id })
    }

@Composable
internal fun minus(amount: Long): String =
    if (amount == 0L) formatBdt(0) else stringResource(R.string.minus, formatBdt(amount))

@Composable
internal fun AmountRow(label: String, amount: String, style: TextStyle = MaterialTheme.typography.bodyLarge) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = style)
        Text(amount, style = style)
    }

@Composable
internal fun Problem(message: String) = Text(message, color = MaterialTheme.colorScheme.error)
