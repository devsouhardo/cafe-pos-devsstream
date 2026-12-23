package com.devsstream.cafepos.ui.order

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devsstream.cafepos.R
import com.devsstream.cafepos.data.order.OrderEntity
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.receiptNumber
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.businessDateTime
import com.devsstream.cafepos.ui.formatBdt

/** Lists the orders saved on this phone, or shows the one that is open. Works offline. */
@Composable
internal fun HistoryScreen(viewModel: HistoryViewModel, unsynced: Int, onClose: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Kept here, so that going back from an order returns to the same place in the list.
    val list = rememberLazyListState()
    val sale = state.sale
    val back = if (sale == null) onClose else viewModel::close

    BackHandler(onBack = back)
    if (sale == null) {
        OrderList(state.orders, unsynced, list, viewModel::open, back)
    } else {
        OrderDetails(sale, state.retryFailed, { viewModel.retry(sale.order.clientOrderId) }, back)
    }
}

@Composable
private fun OrderList(
    orders: List<OrderEntity>?,
    unsynced: Int,
    list: LazyListState,
    onOpen: (clientOrderId: String) -> Unit,
    onBack: () -> Unit,
) = Page(stringResource(R.string.orders), onBack) { padding ->
    Column(Modifier.padding(padding)) {
        Text(
            stringResource(R.string.unsynced_count, unsynced),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        if (orders?.isEmpty() == true) Text(stringResource(R.string.history_empty), Modifier.padding(16.dp))
        LazyColumn(state = list) {
            items(orders.orEmpty(), key = { it.id }) { order ->
                ListItem(
                    modifier = Modifier.clickable { onOpen(order.clientOrderId) },
                    supportingContent = {
                        Column {
                            Text(businessDateTime(order.paidAt ?: order.createdAt))
                            Text(stringResource(order.status.label), color = order.status.color)
                        }
                    },
                    trailingContent = { Text(formatBdt(order.payable)) },
                ) { Text(order.receiptNumber ?: stringResource(R.string.no_receipt)) }
            }
        }
    }
}

@Composable
private fun OrderDetails(sale: OrderWithDetails, retryFailed: Boolean, onRetry: () -> Unit, onBack: () -> Unit) =
    Page(stringResource(R.string.order), onBack) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            val order = sale.order
            val receipt = order.receiptNumber
            Column {
                Text(
                    receipt?.let { stringResource(R.string.receipt, it) } ?: stringResource(R.string.no_receipt),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(businessDateTime(order.paidAt ?: order.createdAt))
            }
            UploadStatus(order, retryFailed, onRetry)
            HorizontalDivider()
            sale.payments.sortedBy { it.id }.forEach { PaymentSummary(it, onReceipt = receipt != null) }
            HorizontalDivider()
            SaleSummary(sale)
        }
    }

@Composable
private fun UploadStatus(order: OrderEntity, retryFailed: Boolean, onRetry: () -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(order.status.label),
            color = order.status.color,
            style = MaterialTheme.typography.titleMedium,
        )
        when (order.status) {
            OrderStatus.PENDING_SYNC -> Text(stringResource(R.string.pending_sync_help))
            OrderStatus.FAILED -> Text(stringResource(R.string.failed_help))
            OrderStatus.SYNCED -> Text(stringResource(R.string.server_order_no, order.serverOrderNo.orEmpty()))
            OrderStatus.AWAITING_PAYMENT, OrderStatus.CANCELLED -> Unit
        }
        if (order.status != OrderStatus.SYNCED && order.uploadFailures > 0) {
            AmountRow(stringResource(R.string.failed_tries), order.uploadFailures.toString())
        }
        if (order.status == OrderStatus.FAILED) {
            if (retryFailed) Problem(stringResource(R.string.save_failed))
            Button(onRetry, Modifier.fillMaxWidth()) { Text(stringResource(R.string.retry_upload)) }
        }
    }

private val OrderStatus.label: Int
    get() = when (this) {
        OrderStatus.AWAITING_PAYMENT -> R.string.status_awaiting_payment
        OrderStatus.CANCELLED -> R.string.status_cancelled
        OrderStatus.PENDING_SYNC -> R.string.status_pending_sync
        OrderStatus.SYNCED -> R.string.status_synced
        OrderStatus.FAILED -> R.string.status_failed
    }

private val OrderStatus.color: Color
    @Composable get() =
        if (this == OrderStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
