package com.devsstream.cafepos.ui.order

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.devsstream.cafepos.R
import com.devsstream.cafepos.data.catalog.RefreshResult
import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.ui.formatBdt

@Composable
internal fun FirstLaunchScreen(refresh: RefreshResult?, onRefresh: () -> Unit) = Scaffold { padding ->
    Column(
        Modifier.fillMaxSize().padding(padding).padding(24.dp),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        // Right after a good reply the catalog is still being read from storage.
        if (refresh == null || refresh == RefreshResult.UPDATED) {
            CircularProgressIndicator()
            Text(stringResource(R.string.loading_menu))
        } else {
            Text(
                stringResource(R.string.first_load_failed),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text(stringResource(R.string.first_load_help), textAlign = TextAlign.Center)
            Button(onRefresh) { Text(stringResource(R.string.try_again)) }
        }
    }
}

@Composable
internal fun MenuScreen(
    catalog: Catalog,
    refresh: RefreshResult?,
    cart: CartState,
    unsynced: Int,
    viewModel: OrderViewModel,
    onOpenHistory: () -> Unit,
    onOpenSummary: () -> Unit,
) = Scaffold(
    bottomBar = { if (cart.lines.isNotEmpty()) CartBar(cart, viewModel::openCart) },
) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.menu_version, catalog.version))
            }
            RefreshButton(refresh, viewModel::refresh)
        }
        RefreshProblem(refresh, Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onOpenHistory, Modifier.weight(1f)) {
                Text(
                    if (unsynced == 0) {
                        stringResource(R.string.orders)
                    } else {
                        stringResource(R.string.orders_unsynced, unsynced)
                    },
                )
            }
            OutlinedButton(onOpenSummary, Modifier.weight(1f)) { Text(stringResource(R.string.daily_summary)) }
        }
        LazyColumn {
            catalog.products.groupBy { it.category }.forEach { (category, products) ->
                item(key = "category $category") {
                    Text(
                        category,
                        Modifier.padding(start = 16.dp, top = 16.dp),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                items(products, key = { it.id }) { product ->
                    ListItem(
                        modifier = Modifier.clickable { viewModel.addProduct(product) },
                        trailingContent = { Text(formatBdt(product.basePrice)) },
                    ) { Text(product.name) }
                }
            }
        }
    }
}

@Composable
private fun CartBar(cart: CartState, onOpen: () -> Unit) = Surface(tonalElevation = 3.dp) {
    val units = cart.lines.sumOf { it.cartLine.line.quantity }
    val items = pluralStringResource(R.plurals.items, units, units)
    val summary = listOfNotNull(items, cart.priced?.let { formatBdt(it.payable) }).joinToString(" · ")
    Button(onOpen, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
        Text(stringResource(R.string.open_cart, summary))
    }
}

@Composable
internal fun RefreshButton(refresh: RefreshResult?, onRefresh: () -> Unit) =
    TextButton(onRefresh, enabled = refresh != null) {
        Text(stringResource(if (refresh == null) R.string.refreshing else R.string.refresh))
    }

@Composable
internal fun RefreshProblem(refresh: RefreshResult?, modifier: Modifier = Modifier) {
    val message = when (refresh) {
        RefreshResult.OFFLINE -> R.string.refresh_offline
        RefreshResult.SERVER_ERROR -> R.string.refresh_failed
        RefreshResult.UPDATED, null -> return
    }
    Text(stringResource(message), modifier, color = MaterialTheme.colorScheme.error)
}

@Preview
@Composable
private fun FirstLaunchPreview() {
    MaterialTheme { FirstLaunchScreen(RefreshResult.OFFLINE, onRefresh = {}) }
}
