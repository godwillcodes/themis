package codes.godwill.themis.core.categories

/**
 * A category, by its stable ID: "food.groceries" for a leaf under a group, or "transfers" for a
 * group that has no leaves and is chosen as it is. The owner's answers are stored as this ID, so
 * renaming a category never loses a label.
 *
 * IDs use a-z, 0-9, underscore and at most one dot. They are not private (they name a kind of
 * spending, never a merchant or a person), so [toString] prints them.
 */
@JvmInline
value class CategoryId(val value: String) {
    init {
        require(PATTERN.matches(value)) { "A category ID is one or two dot-separated words of a-z, 0-9 and underscore." }
    }

    /** The top-level group: "food" for "food.groceries", itself for "transfers". */
    val group: CategoryId get() = CategoryId(value.substringBefore('.'))

    override fun toString(): String = value

    private companion object {
        val PATTERN = Regex("[a-z0-9_]{1,30}(?:\\.[a-z0-9_]{1,30})?")
    }
}

/** One choosable category. [groupName] is the display name of its top-level group. */
data class Category(val id: CategoryId, val name: String, val groupName: String)

/**
 * A top-level group. A group with [children] is a heading; the owner picks one of its children.
 * A group without children ("transfers", "fees", "cash", "other") is itself choosable.
 */
data class CategoryGroup(val id: CategoryId, val name: String, val children: List<Category>) {
    /** What the picker offers under this heading: the children, or the group itself when it has none. */
    val choices: List<Category> get() = children.ifEmpty { listOf(Category(id, name, name)) }
}

/**
 * The generic two-level category list, the same for everyone and kept in the repository.
 *
 * Built for spending in Kenya: matatu fares, M-PESA and Airtel Money tills and paybills, prepaid
 * electricity tokens, airtime and bundles, chama contributions, church giving and betting all
 * have a place. Detail without clutter: 16 groups and 48 choices. Every ID here is stable;
 * [resolve] maps the IDs of the app's earlier starter list onto these.
 */
object CategoryTree {

    private fun group(id: String, name: String, vararg children: Pair<String, String>) = CategoryGroup(
        CategoryId(id),
        name,
        children.map { (child, childName) -> Category(CategoryId("$id.$child"), childName, name) },
    )

    val groups: List<CategoryGroup> = listOf(
        group("food", "Food", "groceries" to "Groceries", "eating_out" to "Eating out", "delivery" to "Food delivery"),
        group(
            "transport", "Transport",
            "ride_hailing" to "Ride-hailing", "matatu" to "Matatu and bus", "fuel" to "Fuel",
            "parking" to "Parking and tolls", "travel" to "Flights and trains",
        ),
        group("home", "Home", "rent" to "Rent", "household" to "Household", "gas" to "Cooking gas", "repairs" to "Repairs and hardware"),
        group(
            "bills", "Bills",
            "electricity" to "Electricity", "water" to "Water", "airtime_data" to "Airtime and data", "internet_tv" to "Internet and TV",
        ),
        group("health", "Health", "pharmacy" to "Pharmacy", "medical" to "Doctor and hospital", "insurance" to "Insurance", "fitness" to "Fitness"),
        group("entertainment", "Entertainment", "alcohol" to "Alcohol", "outings" to "Outings and events", "betting" to "Betting"),
        group(
            "shopping", "Shopping",
            "online" to "Online shopping", "clothes" to "Clothes", "electronics" to "Electronics", "personal_care" to "Salon and personal care",
        ),
        group("subscriptions", "Subscriptions", "digital" to "Streaming and apps", "software" to "Software and cloud"),
        group(
            "people", "People",
            "family" to "Family", "friends" to "Friends", "gift" to "Gift", "support" to "Support and contributions",
            "giving" to "Church and charity",
        ),
        group("work", "Work and education", "school_fees" to "School fees", "courses" to "Courses and books", "work_costs" to "Work costs"),
        group("finance", "Savings and loans", "savings" to "Savings and investments", "chama" to "Chama", "loans" to "Loan repayments"),
        group(
            "income", "Income",
            "salary" to "Salary", "business" to "Business and side income", "from_people" to "From people", "other" to "Other income",
        ),
        group("transfers", "Transfers between my accounts"),
        group("fees", "Fees and charges"),
        group("cash", "Cash"),
        group("other", "Other"),
    )

    /** Every choosable category, in list order. */
    val choices: List<Category> = groups.flatMap { it.choices }

    /**
     * Headings that may also be chosen as they are. Money to or from a person shows a person, not a
     * relationship, so "People" itself is an answer when the owner does not want to say more; its
     * children (Family, Friends...) stay choosable too. Not in [choices], whose size and order are
     * the generic list's.
     */
    val headingChoices: List<Category> = listOf(Category(CategoryId("people"), "People", "People"))

    init {
        // The owner's own categories end in "own_" plus a suffix (OwnCategories); no built-in ID may look like one.
        require((choices + headingChoices).none { it.id.value.substringAfterLast('.').startsWith("own_") }) { "A built-in ID uses the own-category prefix." }
        require(groups.none { it.id.value.startsWith("own_") }) { "A built-in group uses the own-category prefix." }
    }

    private val byId: Map<CategoryId, Category> = (choices + headingChoices).associateBy { it.id }
    private val groupById: Map<CategoryId, CategoryGroup> = groups.associateBy { it.id }

    /** The choosable category with this ID, or null. A heading with children is not choosable, except one in [headingChoices]. */
    fun byId(id: CategoryId): Category? = byId[id]

    /** The top-level group a category belongs to, or null when its group is not in this list. */
    fun groupOf(id: CategoryId): CategoryGroup? = groupById[id.group]

    /** True when [id] is a choosable category in this list. */
    fun contains(id: CategoryId): Boolean = id in byId

    /** A choosable category by ID text. Throws for an ID that is not in this list, so a typo fails at start-up. */
    fun of(value: String): CategoryId = CategoryId(value).also { require(it in byId) { "Not a category in the tree." } }

    /**
     * IDs from the app's earlier starter list that changed. Everything else in that list kept its ID.
     */
    private val LEGACY: Map<String, String> = mapOf(
        "home.electricity" to "bills.electricity",
        "home.water" to "bills.water",
        "bills.airtime" to "bills.airtime_data",
        "bills.subscriptions" to "subscriptions.digital",
        "bills.bank_charges" to "fees",
        "entertainment.streaming" to "subscriptions.digital",
        "other.savings" to "finance.savings",
        "other.other" to "other",
    )

    /**
     * A stored label as a category: the current ID, an earlier ID mapped onto its successor, or
     * null when the text is not a category in this list (the app keeps showing such text as it is).
     */
    fun resolve(stored: String): CategoryId? {
        val text = LEGACY[stored] ?: stored
        val id = runCatching { CategoryId(text) }.getOrNull() ?: return null
        return id.takeIf { it in byId }
    }

    // The categories the rules decide structurally, named once.
    val TRANSFERS: CategoryId = of("transfers")
    val FEES: CategoryId = of("fees")
    val CASH: CategoryId = of("cash")
    val OTHER: CategoryId = of("other")
    val LOANS: CategoryId = of("finance.loans")
    val AIRTIME_DATA: CategoryId = of("bills.airtime_data")
    val ELECTRICITY: CategoryId = of("bills.electricity")
    val DIGITAL: CategoryId = of("subscriptions.digital")
    val ONLINE_SHOPPING: CategoryId = of("shopping.online")
    val PEOPLE: CategoryId = of("people")
    val FROM_PEOPLE: CategoryId = of("income.from_people")
}
