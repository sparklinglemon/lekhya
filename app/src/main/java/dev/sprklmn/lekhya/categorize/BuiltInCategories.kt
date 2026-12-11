package dev.sprklmn.lekhya.categorize

import dev.sprklmn.lekhya.data.CategoryKind

/**
 * A category Lekhya starts with. [key] is its stable seed key; the user may rename it, archive it, recolour it. A
 * subcategory names its built-in [parent] by key and has the parent's kind.
 */
data class BuiltInCategory(
    val key: String,
    val name: String,
    val emoji: String,
    /** ARGB. */
    val color: Int,
    val kind: CategoryKind,
    /** Left out of the totals: only Self transfer. */
    val excludes: Boolean = false,
    val parent: String? = null,
)

/** The starting set, in the order the picker shows them. Keys never change: guesses and the seeds find rows by them. */
object BuiltInCategories {
    const val FOOD = "food"
    const val GROCERIES = "groceries"
    const val SHOPPING = "shopping"
    const val TRANSPORT = "transport"
    const val TRAVEL = "travel"
    const val BILLS = "bills"
    const val RENT = "rent"
    const val EMI = "emi"
    const val HEALTH = "health"
    const val ENTERTAINMENT = "entertainment"
    const val EDUCATION = "education"
    const val PERSONAL_CARE = "personal_care"
    const val INVESTMENTS = "investments"
    const val CASH = "cash"
    const val FAMILY = "family"
    const val GIFTS = "gifts"
    const val OTHER = "other"
    const val SALARY = "salary"
    const val REFUND = "refund"
    const val INTEREST = "interest"
    const val FROM_FAMILY = "from_family"
    const val OTHER_INCOME = "other_income"
    const val SELF_TRANSFER = "self_transfer"

    const val RESTAURANTS = "restaurants"
    const val FOOD_DELIVERY = "food_delivery"
    const val CAFES = "cafes"
    const val CLOTHING = "clothing"
    const val ELECTRONICS = "electronics"
    const val FUEL = "fuel"
    const val CABS = "cabs"
    const val METRO_BUS = "metro_bus"
    const val TOLLS_PARKING = "tolls_parking"
    const val FLIGHTS = "flights"
    const val TRAINS = "trains"
    const val STAYS = "stays"
    const val MOBILE_INTERNET = "mobile_internet"
    const val ELECTRICITY = "electricity"
    const val DTH = "dth"
    const val WATER_GAS = "water_gas"
    const val MEDICINES = "medicines"
    const val DOCTORS = "doctors"
    const val FITNESS = "fitness"
    const val STREAMING = "streaming"
    const val MOVIES_EVENTS = "movies_events"
    const val STOCKS = "stocks"
    const val MUTUAL_FUNDS = "mutual_funds"

    private fun expense(key: String, name: String, emoji: String, color: Long) =
        BuiltInCategory(key, name, emoji, color.toInt(), CategoryKind.EXPENSE)

    private fun income(key: String, name: String, emoji: String, color: Long) =
        BuiltInCategory(key, name, emoji, color.toInt(), CategoryKind.INCOME)

    /**
     * The top-level categories, as version 4 seeded them. Never add to it: [dev.sprklmn.lekhya.data.CategorySeed.insert]
     * runs it in the upgrade to version 4, whose table has no room for anything newer.
     */
    val ALL: List<BuiltInCategory> = listOf(
        expense(FOOD, "Food & dining", "🍽", 0xFFE57373),
        expense(GROCERIES, "Groceries", "🛒", 0xFF81C784),
        expense(SHOPPING, "Shopping", "🛍", 0xFFBA68C8),
        expense(TRANSPORT, "Transport", "🚕", 0xFFFFB74D),
        expense(TRAVEL, "Travel", "✈️", 0xFF4FC3F7),
        expense(BILLS, "Bills & utilities", "💡", 0xFFFFD54F),
        expense(RENT, "Rent", "🏠", 0xFFA1887F),
        expense(EMI, "EMI & loans", "🏦", 0xFF90A4AE),
        expense(HEALTH, "Health", "💊", 0xFFF06292),
        expense(ENTERTAINMENT, "Entertainment & subscriptions", "🎬", 0xFF9575CD),
        expense(EDUCATION, "Education", "📚", 0xFF4DB6AC),
        expense(PERSONAL_CARE, "Personal care", "💇", 0xFFF48FB1),
        expense(INVESTMENTS, "Investments", "📈", 0xFF66BB6A),
        expense(CASH, "Cash withdrawal", "💵", 0xFFAED581),
        expense(FAMILY, "Family & friends", "👪", 0xFFFF8A65),
        expense(GIFTS, "Gifts & donations", "🎁", 0xFFE1BEE7),
        expense(OTHER, "Other", "📦", 0xFFBDBDBD),
        income(SALARY, "Salary", "💼", 0xFF43A047),
        income(REFUND, "Refund", "↩️", 0xFF26A69A),
        income(INTEREST, "Interest & cashback", "🪙", 0xFF7CB342),
        income(FROM_FAMILY, "From family & friends", "🤝", 0xFFFFA726),
        income(OTHER_INCOME, "Other income", "💰", 0xFF9E9E9E),
        BuiltInCategory(SELF_TRANSFER, "Self transfer", "🔁", 0xFF78909C.toInt(), CategoryKind.BOTH, excludes = true),
    )

    private val byKey = ALL.associateBy { it.key }

    private fun sub(parent: String, key: String, name: String, emoji: String): BuiltInCategory {
        val top = byKey.getValue(parent)
        return BuiltInCategory(key, name, emoji, top.color, top.kind, parent = parent)
    }

    /** The subcategories version 12 seeds, in the order they show under their parent. */
    val SUBCATEGORIES: List<BuiltInCategory> = listOf(
        sub(FOOD, RESTAURANTS, "Restaurants", "🍽"),
        sub(FOOD, FOOD_DELIVERY, "Food delivery", "🛵"),
        sub(FOOD, CAFES, "Cafés & snacks", "☕"),
        sub(SHOPPING, CLOTHING, "Clothing", "👕"),
        sub(SHOPPING, ELECTRONICS, "Electronics", "💻"),
        sub(TRANSPORT, FUEL, "Fuel", "⛽"),
        sub(TRANSPORT, CABS, "Cabs & autos", "🚕"),
        sub(TRANSPORT, METRO_BUS, "Metro & bus", "🚌"),
        sub(TRANSPORT, TOLLS_PARKING, "Tolls & parking", "🛣"),
        sub(TRAVEL, FLIGHTS, "Flights", "✈️"),
        sub(TRAVEL, TRAINS, "Trains", "🚆"),
        sub(TRAVEL, STAYS, "Hotels & stays", "🏨"),
        sub(BILLS, MOBILE_INTERNET, "Mobile & internet", "📱"),
        sub(BILLS, ELECTRICITY, "Electricity", "💡"),
        sub(BILLS, DTH, "DTH & cable", "📡"),
        sub(BILLS, WATER_GAS, "Water & gas", "💧"),
        sub(HEALTH, MEDICINES, "Medicines", "💊"),
        sub(HEALTH, DOCTORS, "Doctors & tests", "🩺"),
        sub(HEALTH, FITNESS, "Fitness", "🏋"),
        sub(ENTERTAINMENT, STREAMING, "Streaming", "📺"),
        sub(ENTERTAINMENT, MOVIES_EVENTS, "Movies & events", "🎟"),
        sub(INVESTMENTS, STOCKS, "Stocks", "📊"),
        sub(INVESTMENTS, MUTUAL_FUNDS, "Mutual funds", "💹"),
    )

    private val parents: Map<String, String> = SUBCATEGORIES.associate { it.key to it.parent!! }

    /** The built-in parent of the built-in subcategory [key]; null for a top-level key. */
    fun parentOf(key: String): String? = parents[key]
}
