package codes.godwill.themis.core.categories

/**
 * A well-known brand: its identity [id], its category, and the clean-name forms it is printed
 * under. An alias in [aliases] matches when the clean name starts with it, compared without
 * spaces, so "quick mart" and "quickmart" are one. An alias in [exactAliases] matches only a clean
 * name that is that alias and nothing more, or that alias followed only by words in
 * [continuations]: for brand words that are also ordinary words and so begin other names ("total"
 * fuel against "total hardware", "bolt" rides against "bolt and nut hardware"). The ID is always
 * one of the two lists.
 *
 * A null [category] is a brand that spans several categories (an insurer that also runs unit
 * trusts): its printed forms are still one identity, but the keywords decide or the app asks.
 */
data class Brand(
    val id: String,
    val category: CategoryId?,
    val aliases: List<String>,
    val exactAliases: List<String> = emptyList(),
    val continuations: Set<String> = emptySet(),
)

/** A brand found at the start of a clean name, and the words left after its alias. */
data class BrandMatch(val brand: Brand, val rest: List<String>) {
    /**
     * True when the words after the alias hold a keyword of a different group from the brand's
     * ("totalenergies cafe"): the name says something the brand does not, so the app asks.
     */
    val contradicted: Boolean
        get() = brand.category != null && rest.isNotEmpty() &&
            StarterMap.keywordCategory(rest.joinToString(" "))?.let { it.group != brand.category.group } == true
}

/**
 * The generic starter map: public brand names of well-known Kenyan merchants, utilities and
 * online services, kept in the repository and the same for everyone. Nothing here is personal;
 * the owner's own merchant and person labels live only on the phone ([CategoryMemory]).
 */
object StarterMap {

    /** A brand whose ID matches as a prefix. */
    private fun b(id: String, category: String?, vararg aliases: String, exact: List<String> = emptyList()) =
        Brand(id, category?.let(CategoryTree::of), listOf(id) + aliases, exact)

    /**
     * A brand whose ID is an ordinary English or Swahili word (or ambiguous on its own): the ID
     * matches only the whole name, or the ID followed only by [then] words.
     */
    private fun w(id: String, category: String?, vararg aliases: String, exact: List<String> = emptyList(), then: Set<String> = emptySet()) =
        Brand(id, category?.let(CategoryTree::of), aliases.toList(), listOf(id) + exact, then)

    val brands: List<Brand> = listOf(
        // Groceries and supermarkets
        b("naivas", "food.groceries"),
        b("quickmart", "food.groceries", "quick mart"),
        b("carrefour", "food.groceries", "majid al futtaim"),
        b("chandarana", "food.groceries", "chandarana foodplus"),
        b("cleanshelf", "food.groceries", "clean shelf"),
        b("magunas", "food.groceries"),
        b("khetia", "food.groceries", "khetias"),
        b("eastmatt", "food.groceries"),
        w("kenchic", "food.groceries"),
        b("kenchic inn", "food.eating_out"),
        // Eating out
        b("java house", "food.eating_out", exact = listOf("java")),
        b("artcaffe", "food.eating_out", "art caffe"),
        b("kfc", "food.eating_out"),
        b("chicken inn", "food.eating_out"),
        b("pizza inn", "food.eating_out"),
        b("galitos", "food.eating_out"),
        w("dominos", "food.eating_out", "dominos pizza"),
        b("pizza hut", "food.eating_out"),
        w("subway", "food.eating_out"),
        b("burger king", "food.eating_out"),
        b("cjs", "food.eating_out"),
        b("big square", "food.eating_out"),
        b("kahawa tungu", "food.eating_out"),
        b("dormans", "food.eating_out"),
        b("starbucks", "food.eating_out"),
        // Food delivery
        b("glovo", "food.delivery"),
        b("uber eats", "food.delivery"),
        b("bolt food", "food.delivery"),
        // Ride-hailing and transport
        b("uber", "transport.ride_hailing"),
        w("bolt", "transport.ride_hailing", "taxify", then = setOf("eu", "ride", "rides")),
        b("little cab", "transport.ride_hailing", "little ride", exact = listOf("little")),
        w("faras", "transport.ride_hailing"),
        b("super metro", "transport.matatu"),
        b("easy coach", "transport.matatu", "easycoach"),
        b("modern coast", "transport.matatu"),
        b("madaraka express", "transport.travel", "kenya railways", exact = listOf("sgr")),
        b("kenya airways", "transport.travel"),
        b("jambojet", "transport.travel"),
        b("safarilink", "transport.travel"),
        b("totalenergies", "transport.fuel", "total energies", exact = listOf("total")),
        b("rubis", "transport.fuel"),
        b("vivo energy", "transport.fuel", exact = listOf("shell")),
        b("ola energy", "transport.fuel"),
        b("kenol", "transport.fuel", "kenol kobil"),
        b("national oil", "transport.fuel"),
        // Bills
        b("kplc", "bills.electricity", "kenya power"),
        b("safaricom", "bills.airtime_data"),
        b("safaricom home", "bills.internet_tv"),
        b("airtel", "bills.airtime_data"),
        b("telkom", "bills.airtime_data"),
        w("faiba", "bills.internet_tv", "faiba 4g", exact = listOf("jtl")),
        b("zuku", "bills.internet_tv", exact = listOf("wananchi")),
        b("dstv", "bills.internet_tv", "multichoice"),
        b("gotv", "bills.internet_tv"),
        b("startimes", "bills.internet_tv"),
        b("nairobi water", "bills.water", "nairobi city water"),
        b("mombasa water", "bills.water", "mowasco"),
        b("nakuru water", "bills.water", "nawassco"),
        b("kisumu water", "bills.water", "kiwasco"),
        b("eldoret water", "bills.water", "eldowas"),
        b("nyeri water", "bills.water", "nyewasco"),
        b("thika water", "bills.water", "thiwasco"),
        b("ruiru juja water", "bills.water", "rujwasco"),
        // Health
        w("goodlife", "health.pharmacy", "goodlife pharmacy"),
        b("haltons", "health.pharmacy"),
        b("pharmaplus", "health.pharmacy"),
        b("mydawa", "health.pharmacy"),
        // "Aga Khan" alone is a hospital, a university, schools or an academy: only the hospital is named.
        b("aga khan hospital", "health.medical", "aga khan university hospital"),
        b("nairobi hospital", "health.medical"),
        b("mp shah", "health.medical"),
        w("lancet", "health.medical"),
        w("jubilee", "health.insurance", "jubilee insurance", "jubilee health", then = setOf("insurance", "health")),
        // Britam and AAR sell insurance and also run unit trusts or clinics: the keywords decide, or the app asks.
        w("britam", null),
        w("aar", null),
        b("aar insurance", "health.insurance"),
        // Betting
        b("sportpesa", "entertainment.betting"),
        b("betika", "entertainment.betting"),
        b("odibets", "entertainment.betting"),
        b("mozzart", "entertainment.betting", "mozzartbet"),
        b("betway", "entertainment.betting"),
        // Outings
        b("imax", "entertainment.outings"),
        b("century cinemax", "entertainment.outings"),
        // Online shopping
        b("jumia", "shopping.online"),
        b("kilimall", "shopping.online"),
        b("aliexpress", "shopping.online"),
        b("alibaba", "shopping.online"),
        w("amazon", "shopping.online", "amzn", then = setOf("com", "mktp", "mktplace", "marketplace", "retail")),
        b("temu", "shopping.online"),
        b("shein", "shopping.clothes"),
        // Shops
        b("text book centre", "work.courses", "textbook centre", exact = listOf("tbc")),
        b("hotpoint", "shopping.electronics"),
        // Sports gear: the tree has no sports shop, so it is the fitness choice.
        w("decathlon", "health.fitness"),
        b("lc waikiki", "shopping.clothes"),
        b("mr price", "shopping.clothes"),
        w("bata", "shopping.clothes", "bata shoes"),
        // Streaming and apps
        b("netflix", "subscriptions.digital"),
        b("spotify", "subscriptions.digital"),
        b("showmax", "subscriptions.digital"),
        b("youtube", "subscriptions.digital"),
        w("google", "subscriptions.digital", "google play", "google one", "google storage", then = setOf("youtube")),
        b("google cloud", "subscriptions.software", "google workspace", "gsuite", "g suite"),
        w("apple", "subscriptions.digital", "itunes", "apple music", "apple tv", "icloud", then = setOf("com", "bill", "services")),
        b("prime video", "subscriptions.digital", "amazon prime"),
        b("disney plus", "subscriptions.digital", "disneyplus"),
        b("boomplay", "subscriptions.digital"),
        w("audible", "subscriptions.digital"),
        // Software and cloud
        b("openai", "subscriptions.software", "chatgpt"),
        w("anthropic", "subscriptions.software", "claude ai"),
        b("microsoft", "subscriptions.software", "msft"),
        b("aws", "subscriptions.software", "amazon web services"),
        w("adobe", "subscriptions.software"),
        b("github", "subscriptions.software"),
        b("canva", "subscriptions.software"),
        w("notion", "subscriptions.software", "notion so", "notion labs"),
        w("dropbox", "subscriptions.software"),
        b("linkedin", "subscriptions.software"),
        b("namecheap", "subscriptions.software"),
        b("digitalocean", "subscriptions.software", "digital ocean"),
        b("cloudflare", "subscriptions.software"),
    )

    /**
     * Brand IDs that are ordinary words, or that span several categories: each must be exact-only
     * ([w]). [CategoriserTest] checks the list against [brands], so a new such brand added with [b]
     * fails a test.
     */
    internal val WORD_BRANDS = setOf(
        "bolt", "apple", "amazon", "jubilee", "notion", "aar", "google", "subway", "little", "total", "shell", "java",
        "kenchic", "decathlon", "britam", "faras", "wananchi", "lancet", "bata", "adobe", "dropbox", "audible",
        "anthropic", "dominos", "goodlife", "faiba",
    )

    /** Every alias without spaces, to its brand and whether it must be the whole name. */
    private val compactAliases: Map<String, Pair<Brand, Boolean>> = buildMap {
        for (brand in brands) {
            for ((alias, exact) in brand.aliases.map { it to false } + brand.exactAliases.map { it to true }) {
                val earlier = putIfAbsent(alias.replace(" ", ""), brand to exact)
                require(earlier == null || (earlier.first == brand && earlier.second == exact)) { "An alias belongs to one brand." }
            }
        }
    }

    private val byId: Map<String, Brand> = brands.associateBy { it.id }

    /** The brand with this identity, or null. */
    fun brand(id: String): Brand? = byId[id]

    /**
     * The known brand a clean name starts with: the longest run of leading words that, without
     * spaces, is an alias. "java house junction" is Java House; "total hardware" is nothing,
     * because "total" is an exact-only alias. Null too when the brand is [BrandMatch.contradicted]
     * by a keyword in the rest of the name.
     */
    fun brandOf(cleanName: String): Brand? = match(cleanName)?.takeIf { !it.contradicted }?.brand

    /** The brand alias a clean name starts with, contradicted or not, and the words after it. */
    fun match(cleanName: String): BrandMatch? {
        val words = cleanName.split(' ').filter { it.isNotEmpty() }
        for (k in words.size downTo 1) {
            val (brand, exact) = compactAliases[words.subList(0, k).joinToString("")] ?: continue
            val rest = words.subList(k, words.size)
            if (exact && !rest.all { it in brand.continuations }) continue
            return BrandMatch(brand, if (exact) emptyList() else rest)
        }
        return null
    }

    /**
     * Keyword rules on the clean name, in priority order: the first rule with a phrase in the name
     * decides. A phrase is a whole word, or a run of whole words. A rule with [KeywordRule.requiresAny]
     * applies only when one of those words is also in the name: a word that is a keyword only in
     * company ("mart" is groceries in "mini mart" or "food mart", not in "furniture mart"; "rental"
     * is rent only beside "house" or "apartment"). Merchants only, never people.
     *
     * Words left out on purpose, because alone they misfire: "bar" and "lounge" (a juice bar, an
     * airport lounge; "wines", "spirits", "liquor" and "pub" still say alcohol), lone "water" (a
     * bottled-water brand, a water park; water bills come from the water companies in [brands] or
     * "water and sewerage"), and "kitchen" without a food word (kitchen appliances).
     *
     * "fee" and "charges" give [CategoryTree.FEES] even on a SPENDING entry ("EXAMPLE SERVICE
     * CHARGES"). The insights count spending in the fees category into the fees figure, beside the
     * fee printed on an entry, so that money is never counted as both a fee and other spending.
     */
    val keywords: List<KeywordRule> = listOf(
        k("entertainment.alcohol", "wines", "wine", "spirits", "liquor", "liquors", "liquor store", "pub", "brewery", "beers", "tavern"),
        k("health.pharmacy", "pharmacy", "pharmacies", "pharmaceuticals", "pharma", "chemist", "chemists", "drugstore"),
        k(
            "health.medical",
            "hospital", "clinic", "medical", "medical centre", "dental", "dentist", "laboratory", "diagnostics", "optical", "opticians",
        ),
        k("health.insurance", "insurance", "assurance"),
        k("health.fitness", "gym", "fitness"),
        // Before groceries, so that "furniture mart" and "phone mart" are not a grocer.
        k("home.household", "furniture", "furnitures", "interiors", "homeware", "household", "appliances"),
        k("shopping.electronics", "electronics", "phone", "phones", "computers"),
        k("food.groceries", "supermarket", "supermarkets", "minimart", "mini mart", "grocers", "grocery", "groceries", "butchery",
            "greengrocers", "wholesalers", "hypermarket"),
        k("food.groceries", "mart", requires = setOf("mini", "super", "food", "foods", "fresh", "grocers", "grocery", "groceries")),
        k(
            "food.eating_out",
            "hotel", "restaurant", "restaurants", "cafe", "caffe", "coffee", "eatery", "bistro", "diner", "grill",
            "pizza", "pizzeria", "burger", "burgers", "bakery", "fast food", "nyama choma",
        ),
        k("food.eating_out", "kitchen", requires = setOf("food", "foods", "chicken", "fish", "chips", "meals", "nyama", "choma", "tea")),
        k("transport.fuel", "petrol", "petroleum", "fuel", "service station", "filling station", "petrol station"),
        k("transport.parking", "parking", "car park"),
        k("transport.ride_hailing", "taxi", "cab", "cabs"),
        k("transport.travel", "airways", "airlines", "airline", "travel", "travels", "tours", "safaris", "car hire", "car rental"),
        k("transport.travel", "rental", "rentals", "hire", requires = setOf("car", "cars", "vehicle", "vehicles")),
        k("home.rent", "rent", "properties", "property", "apartments", "lettings", "realtors"),
        k(
            "home.rent", "rental", "rentals",
            requires = setOf("house", "houses", "apartment", "apartments", "rent", "flat", "flats", "room", "rooms", "homes"),
        ),
        k("home.repairs", "hardware", "hardwares", "plumbing", "electricals"),
        k("home.gas", "cooking gas", "lpg"),
        k("bills.water", "water and sewerage", "sewerage"),
        k("bills.internet_tv", "internet", "fibre", "fiber", "broadband", "wifi"),
        k("entertainment.betting", "betting", "casino", "lotto", "lottery", "jackpot"),
        k("entertainment.outings", "cinema", "cinemas", "theatre", "tickets", "events"),
        k("shopping.clothes", "fashion", "fashions", "boutique", "clothing", "apparel", "shoes", "wear"),
        k("shopping.personal_care", "salon", "barber", "barbers", "barbershop", "beauty", "spa", "cosmetics", "nails"),
        k("work.school_fees", "school", "schools", "academy", "college", "university", "kindergarten"),
        k("work.courses", "bookshop", "bookstore", "books", "training", "institute"),
        k("people.giving", "church", "ministries", "parish", "cathedral", "mosque", "chapel", "fellowship", "charity", "harambee"),
        k("finance.chama", "chama"),
        k("finance.savings", "savings", "investment", "investments", "unit trust", "money market"),
        k("finance.loans", "loan", "loans"),
        // Last, so that "school fees" is a school and "salon charges" a salon.
        k("fees", "fee", "fees", "charge", "charges", "commission", "excise duty"),
        k("cash", "atm", "cash withdrawal"),
    )

    private fun k(id: String, vararg phrases: String, requires: Set<String> = emptySet()) =
        KeywordRule(CategoryTree.of(id), phrases.toList(), requires)

    /** The category the first matching keyword rule gives the clean name, or null. */
    fun keywordCategory(cleanName: String): CategoryId? {
        val words = cleanName.split(' ').filter { it.isNotEmpty() }
        for (rule in keywords) {
            if (rule.requiresAny.isNotEmpty() && words.none { it in rule.requiresAny }) continue
            if (rule.words.any { p -> (0..words.size - p.size).any { s -> words.subList(s, s + p.size) == p } }) return rule.category
        }
        return null
    }

    /**
     * Words in a foreign card descriptor that say it is a digital purchase: an app store, a game,
     * a subscription. Used only when the merchant is not a known brand.
     */
    private val DIGITAL_HINTS = setOf(
        "app", "apps", "digital", "subscription", "subscriptions", "cloud", "software", "games", "game", "itunes", "play",
        "premium", "pro", "plus", "online", "web", "hosting", "domains", "vpn", "ai",
    )

    fun looksDigital(cleanName: String?): Boolean = cleanName?.split(' ')?.any { it in DIGITAL_HINTS } == true
}

/** One keyword rule: [phrases] give [category], when [requiresAny] is empty or one of its words is also in the name. */
class KeywordRule(val category: CategoryId, val phrases: List<String>, val requiresAny: Set<String> = emptySet()) {
    internal val words: List<List<String>> = phrases.map { it.split(' ') }
}
