package codes.godwill.themis.ui.model

/**
 * A generic two-level category list, the same for everyone. The owner's answers are stored as a
 * category's [CategoryUi.id], so renaming a category here never loses a label. Phase 6 adds
 * merchant rules and suggestions on top; this list is only what the picker offers.
 */
object StarterCategories {
    private fun group(id: String, name: String, vararg children: Pair<String, String>) =
        CategoryGroupUi(name, children.map { (childId, childName) -> CategoryUi("$id.$childId", childName, name) })

    val groups: List<CategoryGroupUi> = listOf(
        group("food", "Food", "groceries" to "Groceries", "eating_out" to "Eating out"),
        group("transport", "Transport", "ride_hailing" to "Ride-hailing", "matatu" to "Matatu and bus", "fuel" to "Fuel"),
        group("home", "Home", "rent" to "Rent", "electricity" to "Electricity", "water" to "Water", "household" to "Household"),
        group("bills", "Bills", "airtime" to "Airtime and data", "subscriptions" to "Subscriptions", "bank_charges" to "Bank charges"),
        group("health", "Health", "pharmacy" to "Pharmacy", "medical" to "Medical"),
        group("entertainment", "Entertainment", "alcohol" to "Alcohol", "outings" to "Outings", "streaming" to "Streaming"),
        group("shopping", "Shopping", "clothes" to "Clothes", "electronics" to "Electronics"),
        group("people", "People", "family" to "Family", "friends" to "Friends", "gift" to "Gift"),
        group("work", "Work and education", "school_fees" to "School fees", "work_costs" to "Work costs"),
        group("other", "Other", "savings" to "Savings", "other" to "Other"),
    )

    private val byId: Map<String, CategoryUi> = groups.flatMap { it.children }.associateBy { it.id }

    fun byId(id: String): CategoryUi? = byId[id]

    /** What a stored category shows as: the category's name, or the stored text if it is not in this list. */
    fun display(stored: String): String = byId[stored]?.name ?: stored
}
