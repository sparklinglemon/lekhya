package dev.sprklmn.lekhya.ui

import androidx.compose.ui.graphics.vector.ImageVector
import dev.sprklmn.lekhya.data.CategoryEntity

/**
 * The line icon each category shows. A category stores an emoji (notifications and the CSV still use it); the emoji
 * Lekhya ships with, and the ones the category editor offers, each stand for one line icon. A category whose emoji has
 * none shows its emoji instead.
 */
object CategoryIcons {
    /** What the category editor offers, in order: an icon and the emoji stored for it. */
    val choices: List<Pair<String, String>> = listOf(
        "restaurant" to "🍽",
        "shopping_cart" to "🛒",
        "shopping_bag" to "🛍",
        "local_taxi" to "🚕",
        "flight" to "✈️",
        "bolt" to "💡",
        "home" to "🏠",
        "account_balance" to "🏦",
        "medication" to "💊",
        "movie" to "🎬",
        "school" to "📚",
        "spa" to "💇",
        "trending_up" to "📈",
        "payments" to "💵",
        "group" to "👪",
        "redeem" to "🎁",
        "inventory_2" to "📦",
        "work" to "💼",
        "undo" to "↩️",
        "savings" to "🪙",
        "handshake" to "🤝",
        "account_balance_wallet" to "💰",
        "sync_alt" to "🔁",
        "local_gas_station" to "⛽",
        "local_cafe" to "☕",
        "local_bar" to "🍺",
        "pets" to "🐾",
        "fitness_center" to "🏋",
        "mobile" to "📱",
        "wifi" to "📶",
        "checkroom" to "👕",
        "sports_esports" to "🎮",
        "child_care" to "👶",
        "build" to "🔧",
        "celebration" to "🎉",
        "moped" to "🛵",
        "directions_bus" to "🚌",
        "train" to "🚆",
        "toll" to "🛣",
        "hotel" to "🏨",
        "live_tv" to "📡",
        "subscriptions" to "📺",
        "local_activity" to "🎟",
        "stethoscope" to "🩺",
        "devices" to "💻",
        "water_drop" to "💧",
        "candlestick_chart" to "📊",
        "pie_chart" to "💹",
        "credit_card" to "💳",
        "category" to "🏷",
    )

    private val byEmoji: Map<String, String> = choices.associate { (icon, emoji) -> normalize(emoji) to icon }

    /** Variation selectors and skin tones vary between keyboards; they don't change which icon an emoji means. */
    private fun normalize(emoji: String): String = emoji.filterNot { it == '️' || it == '︎' }.trim()

    /** The icon name [emoji] stands for; null when it has none. */
    fun nameFor(emoji: String?): String? = emoji?.let { byEmoji[normalize(it)] }

    /** [category]'s line icon: its emoji's, the generic tag for one with no emoji, or null when its emoji has none. */
    fun of(category: CategoryEntity?): ImageVector? = when {
        category == null -> LekhyaIcons.Category
        category.emoji.isNullOrBlank() -> LekhyaIcons.Category
        else -> nameFor(category.emoji)?.let(LekhyaIcons.byName::get)
    }

    fun icon(name: String): ImageVector = LekhyaIcons.byName[name] ?: LekhyaIcons.Category
}
