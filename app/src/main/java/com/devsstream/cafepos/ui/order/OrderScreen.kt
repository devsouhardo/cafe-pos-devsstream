package com.devsstream.cafepos.ui.order

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devsstream.cafepos.R

/** Shows the menu, the order history, the daily summary, the product editor, the cart or checkout, whichever is on top. */
@Composable
fun OrderScreen(viewModel: OrderViewModel = hiltViewModel(), history: HistoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val catalog = state.catalog
    val editor = state.editor
    val checkout = state.checkout
    val unsynced by history.unsynced.collectAsStateWithLifecycle()
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var summaryOpen by rememberSaveable { mutableStateOf(false) }

    BackHandler(checkout != null || editor != null || state.cartOpen, viewModel::back)
    when {
        catalog == null -> FirstLaunchScreen(state.refresh, viewModel::refresh)
        checkout != null -> CheckoutScreen(checkout, state.refresh, viewModel)
        editor != null -> EditorScreen(editor, catalog, viewModel)
        state.cartOpen -> CartScreen(state.cart, catalog, state.refresh, viewModel)
        historyOpen -> HistoryScreen(history, unsynced) { historyOpen = false }
        summaryOpen -> SummaryScreen { summaryOpen = false }
        else -> MenuScreen(
            catalog,
            state.refresh,
            state.cart,
            unsynced,
            viewModel,
            onOpenHistory = { historyOpen = true },
            onOpenSummary = { summaryOpen = true },
        )
    }
}

/** A page below the menu. It has no Back button when [onBack] is null. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(
    title: String,
    onBack: (() -> Unit)?,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { if (onBack != null) TextButton(onBack) { Text(stringResource(R.string.back)) } },
            )
        },
        bottomBar = bottomBar,
        content = content,
    )
}

/** Has no upper limit, because the limits come from the catalog and breaking one is explained. */
@Composable
internal fun Stepper(name: String, value: Int, onChange: (Int) -> Unit, min: Int = 0) {
    val fewer = stringResource(R.string.fewer, name)
    val more = stringResource(R.string.more, name)
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = { onChange(value - 1) },
            modifier = Modifier.semantics { contentDescription = fewer },
            enabled = value > min,
        ) { Text("−") }
        Text(
            value.toString(),
            Modifier.widthIn(min = 32.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedButton(
            onClick = { onChange(value + 1) },
            modifier = Modifier.semantics { contentDescription = more },
        ) { Text("+") }
    }
}
