package com.devsstream.cafepos.ui.order

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.devsstream.cafepos.R
import com.devsstream.cafepos.data.catalog.RefreshResult
import com.devsstream.cafepos.data.order.OrderEntity
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.PaymentEntity
import com.devsstream.cafepos.data.order.change
import com.devsstream.cafepos.data.order.due
import com.devsstream.cafepos.data.order.receiptNumber
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.Tender
import com.devsstream.cafepos.ui.formatBdt

/** Takes the payment, then shows the receipt. Reads only the order, so it works offline. */
@Composable
internal fun CheckoutScreen(checkout: Checkout, refresh: RefreshResult?, viewModel: OrderViewModel) = Page(
    title = stringResource(if (checkout.isPaid) R.string.paid else R.string.checkout),
    onBack = if (checkout.canLeave && !checkout.isPaid) viewModel::back else null,
    bottomBar = {
        if (checkout.isPaid) {
            Surface(tonalElevation = 3.dp) {
                Button(
                    viewModel::back,
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                ) { Text(stringResource(R.string.new_order)) }
            }
        }
    },
) { padding ->
    Column(
        Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        val sale = checkout.sale
        sale.order.receiptNumber?.let {
            Text(stringResource(R.string.receipt, it), style = MaterialTheme.typography.titleLarge)
        }
        sale.payments.sortedBy { it.id }.forEach { PaymentSummary(it, checkout.isPaid) }
        if (!checkout.isPaid) {
            AmountRow(stringResource(R.string.due), formatBdt(sale.due), MaterialTheme.typography.titleLarge)
            if (checkout.saveFailed) Problem(stringResource(R.string.save_failed))
            when {
                checkout.working -> LinearProgressIndicator(Modifier.fillMaxWidth())
                checkout.unresolvedCard != null -> UnresolvedCard(viewModel)
                checkout.needsTime -> NeedsTime(refresh, viewModel::refresh)
                else -> Tenders(sale.due, viewModel)
            }
            if (!checkout.working && checkout.unresolvedCard == null && !checkout.needsTime) Text(leaving(checkout))
        }
        HorizontalDivider()
        SaleSummary(sale)
    }
}

@Composable
private fun leaving(checkout: Checkout): String = stringResource(
    when {
        !checkout.canLeave -> R.string.cannot_cancel
        checkout.sale.payments.isEmpty() -> R.string.prices_fixed
        else -> R.string.back_cancels
    },
)

/** Card first, then cash for all of the rest. See decision D4. */
@Composable
private fun Tenders(due: Long, viewModel: OrderViewModel) {
    // Starts again from the new amount after each approved payment.
    var card by rememberSaveable(due) { mutableStateOf((due / 100).toString()) }
    var cash by rememberSaveable(due) { mutableStateOf("") }

    val cardAmount = card.toPoisha()
    Text(stringResource(R.string.card), style = MaterialTheme.typography.titleMedium)
    AmountField(
        label = stringResource(R.string.card_amount),
        value = card,
        onChange = { card = it },
        problem = if (cardAmount > due) stringResource(R.string.card_max, formatBdt(due)) else null,
    )
    Button(
        { viewModel.payCard(cardAmount) },
        Modifier.fillMaxWidth(),
        enabled = cardAmount in 1..due,
    ) { Text(stringResource(R.string.charge_card, formatBdt(cardAmount))) }

    val tendered = cash.toPoisha()
    Text(stringResource(R.string.cash), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.cash_last))
    AmountField(
        label = stringResource(R.string.cash_received),
        value = cash,
        onChange = { cash = it },
        problem = if (cash.isNotEmpty() && tendered < due) {
            stringResource(R.string.cash_short, formatBdt(due - tendered))
        } else {
            null
        },
    )
    if (cash.isNotEmpty() && tendered >= due) {
        AmountRow(stringResource(R.string.change), formatBdt(tendered - due), MaterialTheme.typography.titleMedium)
    }
    Button(
        { viewModel.payCash(tendered) },
        Modifier.fillMaxWidth(),
        enabled = tendered >= due,
    ) { Text(stringResource(R.string.take_cash)) }
}

@Composable
private fun AmountField(label: String, value: String, onChange: (String) -> Unit, problem: String?) =
    OutlinedTextField(
        value = value,
        onValueChange = { text -> onChange(text.filter { it in '0'..'9' }.take(MAX_DIGITS)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = problem?.let { { Text(it) } },
        isError = problem != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
    )

/** Far above any order, and far below what a Long can hold. */
private const val MAX_DIGITS = 9

private fun String.toPoisha(): Long = (toLongOrNull() ?: 0) * 100

/** Offers no way to charge again, because the money may have been taken. */
@Composable
private fun UnresolvedCard(viewModel: OrderViewModel) {
    Text(stringResource(R.string.card_unknown_help))
    Button(viewModel::checkCard, Modifier.fillMaxWidth()) { Text(stringResource(R.string.check_again)) }
    OutlinedButton({ viewModel.recordCard(approved = true) }, Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.terminal_approved))
    }
    OutlinedButton({ viewModel.recordCard(approved = false) }, Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.terminal_declined))
    }
}

/** Everything is paid, so there is nothing to charge. See decision D3. */
@Composable
private fun NeedsTime(refresh: RefreshResult?, onRefresh: () -> Unit) {
    Text(stringResource(R.string.receipt_needs_time))
    if (refresh == RefreshResult.OFFLINE || refresh == RefreshResult.SERVER_ERROR) {
        Problem(stringResource(R.string.time_failed))
    }
    Button(onRefresh, Modifier.fillMaxWidth(), enabled = refresh != null) {
        Text(stringResource(if (refresh == null) R.string.connecting else R.string.try_again))
    }
}

/** A receipt leaves out the declines, because they are not part of the sale. */
@Composable
internal fun PaymentSummary(payment: PaymentEntity, onReceipt: Boolean) {
    val amount = formatBdt(payment.amount)
    when (payment.status) {
        PaymentStatus.PENDING -> AmountRow(stringResource(R.string.card_waiting), amount)
        PaymentStatus.UNKNOWN -> {
            Problem(stringResource(R.string.card_unknown))
            AmountRow(stringResource(R.string.card), amount)
        }
        PaymentStatus.DECLINED -> if (!onReceipt) {
            val reason = payment.declineReason
            Problem(
                if (reason == null) {
                    stringResource(R.string.card_declined)
                } else {
                    stringResource(R.string.card_declined_reason, reason)
                },
            )
            AmountRow(stringResource(R.string.card), amount)
        }
        PaymentStatus.APPROVED -> when (payment.tender) {
            Tender.CARD -> AmountRow(
                payment.cardAuthCode?.let { stringResource(R.string.card_auth, it) } ?: stringResource(R.string.card),
                amount,
            )
            Tender.CASH -> Column {
                AmountRow(stringResource(R.string.cash), amount)
                AmountRow(stringResource(R.string.cash_handed_over), formatBdt(payment.cashTendered ?: payment.amount))
                AmountRow(
                    stringResource(R.string.change),
                    formatBdt(payment.change),
                    MaterialTheme.typography.titleLarge,
                )
            }
        }
    }
}

/** Everything comes from the saved copy, so a new catalog does not change it. See D5. */
@Composable
internal fun SaleSummary(sale: OrderWithDetails) = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    sale.lines.sortedBy { it.line.position }.forEach { (line, options) ->
        LineSummary(
            name = line.productName,
            size = line.size?.name,
            options = options.sortedBy { it.optionId }.map { it.name to it.quantity },
            quantity = line.quantity,
            unitPrice = line.unitPrice,
            lineTotal = line.lineTotal,
        )
    }
    HorizontalDivider()
    SavedBreakdown(sale.order)
}

@Composable
private fun SavedBreakdown(order: OrderEntity) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val discount = stringResource(R.string.no_order_discount)
    AmountRow(stringResource(R.string.cheapest_free), minus(order.cheapestFreeDiscount))
    AmountRow(stringResource(R.string.happy_hour), minus(order.happyHourDiscount))
    AmountRow(stringResource(R.string.subtotal), formatBdt(order.subtotal))
    AmountRow(
        order.orderDiscountId?.let { stringResource(R.string.with_ids, discount, it) } ?: discount,
        minus(order.orderDiscount),
    )
    AmountRow(stringResource(R.string.vat_amount), formatBdt(order.vat))
    AmountRow(stringResource(R.string.payable), formatBdt(order.payable), MaterialTheme.typography.titleLarge)
}
