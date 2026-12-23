package com.devsstream.cafepos.domain

import kotlinx.serialization.Serializable

/** What the cashier picked for one product. [options] maps an option id to its units, always 1 or more. */
@Serializable
data class Selection(val sizeId: String? = null, val options: Map<String, Int> = emptyMap()) {
    init {
        require(options.values.all { it > 0 }) { "Leave out options that are not taken: $options" }
    }
}

/** The [Violation.groupId] of a size, which is picked like a group but is not one in the catalog. */
const val SIZE_GROUP_ID = "size"

/**
 * [message] is for the cashier. [groupId] or [ruleId] says what was broken. Both are null only for an
 * option that is not in the catalog at all.
 */
data class Violation(val message: String, val groupId: String? = null, val ruleId: String? = null)

/** Every reason why [selection] cannot be sold as [product], or an empty list when it can. */
fun validate(selection: Selection, product: Product, catalog: Catalog): List<Violation> {
    val groups = catalog.modifierGroups.filter { it.id in product.modifierGroupIds }
    val offered = groups.flatMap { group -> group.options.map { it.id } }.toSet()
    // An option that is not offered must be removed, so it can neither meet nor break a rule.
    val selected = selection.options.keys intersect offered
    return listOfNotNull(sizeViolation(selection.sizeId, product)) +
        unavailableOptions(selection.options.keys - offered, product, catalog) +
        groups.flatMap { limitViolations(it, selection.options) } +
        catalog.rules.mapNotNull { ruleViolation(it, selected, offered, product, catalog) }
}

private fun sizeViolation(sizeId: String?, product: Product): Violation? = when {
    sizeId == null && product.sizes.isNotEmpty() ->
        Violation("Choose a size: ${product.sizes.map { it.name }.joinWithOr()}", SIZE_GROUP_ID)
    sizeId != null && product.sizes.none { it.id == sizeId } ->
        Violation("Size $sizeId is not available for ${product.name}", SIZE_GROUP_ID)
    else -> null
}

private fun unavailableOptions(optionIds: Set<String>, product: Product, catalog: Catalog) = optionIds.map { id ->
    Violation(
        message = "${catalog.optionName(id)} is not available for ${product.name}",
        groupId = catalog.modifierGroups.find { group -> group.options.any { it.id == id } }?.id,
    )
}

/** The three limits are independent, so one group can break all of them. */
private fun limitViolations(group: ModifierGroup, units: Map<String, Int>): List<Violation> {
    val taken = group.options.filter { it.id in units }
    val total = taken.sumOf { units.getValue(it.id) }
    return buildList {
        if (group.max != null && total > group.max) {
            add("choose at most ${group.max} in total, not $total")
        }
        if (group.maxDistinct != null && taken.size > group.maxDistinct) {
            add("choose at most ${group.maxDistinct} different, not ${taken.size}")
        }
        if (group.maxPerOption != null) {
            taken.filter { units.getValue(it.id) > group.maxPerOption }.forEach {
                add("choose at most ${group.maxPerOption} of ${it.name}, not ${units.getValue(it.id)}")
            }
        }
    }.map { Violation("${group.name}: $it", groupId = group.id) }
}

private fun ruleViolation(
    rule: OptionRule,
    selected: Set<String>,
    offered: Set<String>,
    product: Product,
    catalog: Catalog,
): Violation? {
    if (rule.optionId !in selected) return null
    val name = catalog.optionName(rule.optionId)
    val message = when (rule) {
        is OptionRule.Requires -> {
            if (rule.anyOf.any { it in selected }) return null
            val choices = rule.anyOf.filter { it in offered }
            if (choices.isEmpty()) {
                // Do not ask for an option that the cashier cannot pick.
                "$name needs ${catalog.optionNames(rule.anyOf)}, not available for ${product.name}"
            } else {
                "$name needs ${catalog.optionNames(choices)}"
            }
        }
        is OptionRule.Excludes -> {
            val conflicts = rule.noneOf.filter { it in selected }
            if (conflicts.isEmpty()) return null
            "$name cannot be combined with ${catalog.optionNames(conflicts)}"
        }
    }
    return Violation(message, ruleId = rule.id)
}

/** Falls back to the id for an option that is no longer in the catalog. */
private fun Catalog.optionName(id: String): String =
    modifierGroups.firstNotNullOfOrNull { group -> group.options.find { it.id == id } }?.name ?: id

private fun Catalog.optionNames(ids: List<String>): String = ids.map(::optionName).joinWithOr()

private fun List<String>.joinWithOr(): String =
    if (size < 2) joinToString() else dropLast(1).joinToString() + " or " + last()
