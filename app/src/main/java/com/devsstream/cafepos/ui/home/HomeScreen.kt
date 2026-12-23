package com.devsstream.cafepos.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.devsstream.cafepos.R
import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.Product
import com.devsstream.cafepos.ui.formatBdt

@Composable
fun HomeScreen(viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    HomeContent(state, viewModel::refresh)
}

@Composable
private fun HomeContent(state: HomeState, onRefresh: () -> Unit) {
    Scaffold { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        if (state.catalog == null) {
            FirstLaunch(state.refresh, onRefresh, modifier)
        } else {
            Menu(state.catalog, state.refresh, onRefresh, modifier)
        }
    }
}

@Composable
private fun FirstLaunch(refresh: RefreshState, onRefresh: () -> Unit, modifier: Modifier) {
    Column(
        modifier.padding(24.dp),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        if (refresh == RefreshState.FAILED) {
            Text(
                stringResource(R.string.first_load_failed),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text(stringResource(R.string.first_load_help), textAlign = TextAlign.Center)
            Button(onRefresh) { Text(stringResource(R.string.try_again)) }
        } else {
            CircularProgressIndicator()
            Text(stringResource(R.string.loading_menu))
        }
    }
}

@Composable
private fun Menu(
    catalog: Catalog,
    refresh: RefreshState,
    onRefresh: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.menu_version, catalog.version))
            }
            TextButton(onRefresh, enabled = refresh != RefreshState.RUNNING) {
                val label = if (refresh == RefreshState.RUNNING) R.string.refreshing else R.string.refresh
                Text(stringResource(label))
            }
        }
        if (refresh == RefreshState.FAILED) {
            Text(
                stringResource(R.string.refresh_failed),
                Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error,
            )
        }
        LazyColumn {
            items(catalog.products, key = { it.id }) { product ->
                ListItem(
                    headlineContent = { Text(product.name) },
                    supportingContent = { Text(product.category) },
                    trailingContent = { Text(formatBdt(product.basePrice)) },
                )
            }
        }
    }
}

@Preview
@Composable
private fun MenuPreview() {
    val catalog = Catalog(
        version = 1,
        vatBasisPoints = 0,
        products = listOf(Product("tea", "Tea", "DRINKS", 50_00)),
        modifierGroups = emptyList(),
        rules = emptyList(),
        promotions = emptyList(),
    )
    MaterialTheme { HomeContent(HomeState(catalog, RefreshState.FAILED), onRefresh = {}) }
}

@Preview
@Composable
private fun FirstLaunchPreview() {
    MaterialTheme { HomeContent(HomeState(null, RefreshState.FAILED), onRefresh = {}) }
}
