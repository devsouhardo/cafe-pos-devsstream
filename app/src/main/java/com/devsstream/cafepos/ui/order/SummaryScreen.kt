package com.devsstream.cafepos.ui.order

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devsstream.cafepos.R
import com.devsstream.cafepos.data.order.DailySummary
import com.devsstream.cafepos.domain.dateToUtc
import com.devsstream.cafepos.domain.shiftDate
import com.devsstream.cafepos.domain.utcToDate
import com.devsstream.cafepos.ui.formatBdt

/** The totals of one business day. Works offline. */
@Composable
internal fun SummaryScreen(viewModel: SummaryViewModel = hiltViewModel(), onClose: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    // The next visit starts on the current day again.
    val back = {
        viewModel.followToday()
        onClose()
    }

    BackHandler(onBack = back)
    Page(stringResource(R.string.daily_summary), back) { padding ->
        val shown = state ?: return@Page
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            DayChooser(shown, viewModel, onPick = { picking = true })
            HorizontalDivider()
            if (shown.summary == null) {
                Text(stringResource(R.string.day_unknown))
            } else {
                Totals(shown.summary)
            }
        }
        if (picking) DayPicker(shown.date ?: shown.today, viewModel::pick) { picking = false }
    }
}

@Composable
private fun DayChooser(state: SummaryState, viewModel: SummaryViewModel, onPick: () -> Unit) {
    val date = state.date
    if (date == null) {
        OutlinedButton(onPick, Modifier.fillMaxWidth()) { Text(stringResource(R.string.choose_day)) }
        return
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        OutlinedButton(onPick, Modifier.fillMaxWidth()) {
            Text(
                if (date == state.today) stringResource(R.string.today_date, date) else date,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            TextButton({ viewModel.pick(shiftDate(date, -1)) }) { Text(stringResource(R.string.previous_day)) }
            if (date != state.today && state.today != null) {
                TextButton(viewModel::followToday) { Text(stringResource(R.string.today)) }
            }
            TextButton({ viewModel.pick(shiftDate(date, 1)) }) { Text(stringResource(R.string.next_day)) }
        }
    }
}

@Composable
private fun Totals(summary: DailySummary) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (summary.orders == 0) Text(stringResource(R.string.no_sales))
    AmountRow(
        stringResource(R.string.total_payable),
        formatBdt(summary.payable),
        MaterialTheme.typography.titleLarge,
    )
    AmountRow(stringResource(R.string.paid_orders), summary.orders.toString())
    AmountRow(
        stringResource(R.string.top_item),
        if (summary.topItem == null) {
            stringResource(R.string.none)
        } else {
            stringResource(R.string.option_quantity, summary.topItem, summary.topItemUnits ?: 0)
        },
    )
    HorizontalDivider()
    AmountRow(stringResource(R.string.cash), formatBdt(summary.cash))
    AmountRow(stringResource(R.string.card), formatBdt(summary.card))
    HorizontalDivider()
    AmountRow(stringResource(R.string.day_unsynced), summary.unsynced.toString())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPicker(date: String?, onPick: (String) -> Unit, onClose: () -> Unit) {
    val picker = rememberDatePickerState(initialSelectedDateMillis = date?.let(::dateToUtc))
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(
                onClick = {
                    picker.selectedDateMillis?.let { onPick(utcToDate(it)) }
                    onClose()
                },
                enabled = picker.selectedDateMillis != null,
            ) { Text(stringResource(R.string.show_day)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    ) { DatePicker(picker, Modifier.verticalScroll(rememberScrollState())) }
}
