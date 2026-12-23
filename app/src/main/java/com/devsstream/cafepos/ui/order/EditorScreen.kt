package com.devsstream.cafepos.ui.order

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.devsstream.cafepos.R
import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.Product
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.ui.formatBdt

@Composable
internal fun EditorScreen(editor: EditorState, catalog: Catalog, viewModel: OrderViewModel) = Page(
    title = editor.product?.name ?: editor.draft.productName,
    onBack = viewModel::back,
    bottomBar = { SaveBar(editor, viewModel::saveDraft) },
) { padding ->
    Column(
        Modifier.padding(padding).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        if (editor.product != null) Choices(editor.draft, editor.product, catalog, viewModel)
    }
}

@Composable
private fun Choices(draft: CartLine, product: Product, catalog: Catalog, viewModel: OrderViewModel) {
    val selection = draft.line.selection
    Text(formatBdt(product.basePrice))
    if (selection != selection.availableFor(product, catalog)) {
        OutlinedButton(viewModel::removeUnavailable) { Text(stringResource(R.string.remove_unavailable)) }
    }
    if (product.sizes.isNotEmpty()) Sizes(product, selection, viewModel::chooseSize)
    catalog.modifierGroups.filter { it.id in product.modifierGroupIds }.forEach { group ->
        Column {
            SectionTitle(group.name)
            group.options.forEach { option ->
                StepperRow(
                    label = priced(option.name, option.price),
                    name = option.name,
                    value = selection.options[option.id] ?: 0,
                    onChange = { viewModel.setOption(option.id, it) },
                )
            }
        }
    }
    val quantity = stringResource(R.string.quantity)
    StepperRow(quantity, quantity, draft.line.quantity, viewModel::setDraftQuantity, min = 1)
}

@Composable
private fun Sizes(product: Product, selection: Selection, onChoose: (String) -> Unit) = Column {
    SectionTitle(stringResource(R.string.size))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        product.sizes.forEach { size ->
            FilterChip(
                selected = size.id == selection.sizeId,
                onClick = { onChoose(size.id) },
                label = { Text(priced(size.name, size.extraPrice)) },
            )
        }
    }
}

@Composable
private fun StepperRow(label: String, name: String, value: Int, onChange: (Int) -> Unit, min: Int = 0) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Stepper(name, value, onChange, min)
    }

@Composable
private fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
private fun priced(name: String, extraPrice: Long): String =
    if (extraPrice == 0L) name else stringResource(R.string.extra_price, name, formatBdt(extraPrice))

/** The problems sit here, next to the button they block, so they stay in view and move nothing. */
@Composable
private fun SaveBar(editor: EditorState, onSave: () -> Unit) = Surface(tonalElevation = 3.dp) {
    Column(Modifier.navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(8.dp)) {
        val problems = if (editor.product == null) {
            listOf(stringResource(R.string.product_gone, editor.draft.productName))
        } else {
            editor.violations.map { it.message }
        }
        if (problems.isNotEmpty()) {
            Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                problems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        Button(onSave, Modifier.fillMaxWidth(), enabled = editor.canSave) {
            Text(stringResource(if (editor.isNew) R.string.add_to_order else R.string.save_changes))
        }
    }
}
