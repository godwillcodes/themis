package codes.godwill.themis.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * How a category family looks: a hue and a glyph, always together (the name is shown beside
 * them too), so a category is never told apart by colour alone. Keyed by the top-level group ID
 * of core's CategoryTree ("food", "transport", ...).
 */
data class CategoryStyle(val slot: CategorySlot, val glyph: ImageVector) {
    /** The hue in the current theme: 3:1 against every surface, checked by ContrastTest. */
    val color: Color
        @Composable @ReadOnlyComposable get() = Themis.tokens.category(slot)

    companion object {
        private val byGroup: Map<String, Pair<CategorySlot, () -> ImageVector>> = mapOf(
            "food" to (CategorySlot.ORANGE to { ThemisIcons.Food }),
            "transport" to (CategorySlot.BLUE to { ThemisIcons.Transport }),
            "home" to (CategorySlot.BROWN to { ThemisIcons.Home }),
            "bills" to (CategorySlot.GOLD to { ThemisIcons.Bills }),
            "health" to (CategorySlot.RED to { ThemisIcons.Health }),
            "entertainment" to (CategorySlot.PINK to { ThemisIcons.Entertainment }),
            "shopping" to (CategorySlot.VIOLET to { ThemisIcons.Shopping }),
            "subscriptions" to (CategorySlot.INDIGO to { ThemisIcons.Subscriptions }),
            "people" to (CategorySlot.TEAL to { ThemisIcons.People }),
            "work" to (CategorySlot.CYAN to { ThemisIcons.Work }),
            "finance" to (CategorySlot.GREEN to { ThemisIcons.Savings }),
            "income" to (CategorySlot.GREEN to { ThemisIcons.Income }),
            "transfers" to (CategorySlot.NEUTRAL to { ThemisIcons.Transfer }),
            "fees" to (CategorySlot.NEUTRAL to { ThemisIcons.Fee }),
            "cash" to (CategorySlot.NEUTRAL to { ThemisIcons.Cash }),
            "other" to (CategorySlot.NEUTRAL to { ThemisIcons.Other }),
        )

        /** Every group ID with a look of its own. */
        val knownGroups: Set<String> get() = byGroup.keys

        /**
         * The look of a category from the name the owner sees ("Groceries", "Transport"), for rows
         * that carry the display name only. Unknown names (a label typed by hand) are NEUTRAL.
         */
        fun ofName(name: String?): CategoryStyle {
            if (name == null) return of(null)
            val groups = codes.godwill.themis.ui.model.Categories.groups
            val id = groups.firstOrNull { it.name == name }?.id
                ?: groups.firstNotNullOfOrNull { g -> g.children.firstOrNull { it.name == name }?.id }
            return of(id)
        }

        /**
         * The look of a category, from a group ID or a full category ID ("food.groceries").
         * Anything unknown is NEUTRAL with the "other" glyph: shown, never dropped.
         */
        fun of(id: String?): CategoryStyle {
            val group = id?.substringBefore('.')
            val (slot, glyph) = byGroup[group] ?: (CategorySlot.NEUTRAL to { ThemisIcons.Other })
            return CategoryStyle(slot, glyph())
        }
    }
}
