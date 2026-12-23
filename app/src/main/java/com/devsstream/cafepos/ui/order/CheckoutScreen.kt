package com.devsstream.cafepos.ui.order

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.devsstream.cafepos.R

/** The order that will be paid. */
@Composable
internal fun CheckoutScreen(checkout: Checkout, onBack: () -> Unit) =
    Page(stringResource(R.string.checkout), onBack) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            checkout.order.lines.forEach { LineSummary(it) }
            HorizontalDivider()
            Breakdown(checkout.order, checkout.catalog)
            Text(stringResource(R.string.prices_fixed))
        }
    }
