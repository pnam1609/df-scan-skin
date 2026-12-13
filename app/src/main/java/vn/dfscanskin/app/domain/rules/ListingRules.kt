package vn.dfscanskin.app.domain.rules

import kotlinx.serialization.json.*
import vn.dfscanskin.app.data.ai.ExtractedListing
import java.text.Normalizer

enum class PriceOperator { LT, LTE }

data class PriceLimit(val operator: PriceOperator, val value: Long)

data class ListingRule(val id: String, val weapon: String, val variant: String, val price: PriceLimit)

data class ListingRuleSet(val version: Int, val rules: List<ListingRule>)

class InvalidListingRules(message: String) : IllegalArgumentException(message)

object ListingRuleRepository {
    private val json = Json { isLenient = false; ignoreUnknownKeys = false }

    fun parseRules(text: String): ListingRuleSet {
        try {
            val root = json.parseToJsonElement(text).jsonObject
            requireKeys(root, setOf("version", "rules"))
            require(integer(root.getValue("version")) == 1L)
            val rows = root.getValue("rules").jsonArray
            require(rows.size <= 500)
            val rules = rows.map { item ->
                val obj = item.jsonObject
                requireKeys(obj, setOf("id", "weapon", "variant", "price"))
                val id = textValue(obj.getValue("id"), 1..80)
                val weapon = normalizedIdentity(textValue(obj.getValue("weapon"), 1..120))
                val variant = normalizedIdentity(textValue(obj.getValue("variant"), 1..160))
                val price = obj.getValue("price").jsonObject
                requireKeys(price, setOf("op", "value"))
                val opText = textValue(price.getValue("op"), 2..3)
                val operator = PriceOperator.valueOf(opText)
                val amount = integer(price.getValue("value"))
                require(amount > 0L)
                ListingRule(id, weapon, variant, PriceLimit(operator, amount))
            }
            require(rules.map { it.id }.distinct().size == rules.size)
            val keys = rules.map { identityKey(it.weapon, it.variant) }
            require(keys.distinct().size == keys.size)
            return ListingRuleSet(1, rules)
        } catch (error: InvalidListingRules) {
            throw error
        } catch (_: Exception) {
            throw InvalidListingRules("Rule JSON is invalid or unsupported")
        }
    }

    private fun integer(value: JsonElement): Long {
        val primitive = value.jsonPrimitive
        require(!primitive.isString && primitive.content.matches(Regex("[0-9]+")))
        return primitive.content.toLong()
    }

    private fun textValue(value: JsonElement, length: IntRange): String {
        val primitive = value.jsonPrimitive
        require(primitive.isString)
        return primitive.content.also { require(it.length in length && it.isNotBlank()) }
    }

    private fun requireKeys(value: JsonObject, expected: Set<String>) {
        require(value.keys == expected)
    }

    internal fun normalizedIdentity(value: String): String {
        val points = Normalizer.normalize(value, Normalizer.Form.NFC).codePoints().toArray()
        val normalized = StringBuilder()
        var pendingSpace = false
        points.forEach { point ->
            if (Character.isWhitespace(point) || Character.isSpaceChar(point)) {
                pendingSpace = normalized.isNotEmpty()
            } else {
                if (pendingSpace) normalized.append(' ')
                normalized.appendCodePoint(point)
                pendingSpace = false
            }
        }
        return normalized.toString()
    }

    internal fun identityKey(weapon: String, variant: String): Pair<String, String> = weapon to variant
}

enum class RuleMatchStatus { MATCH, NO_MATCH, NEEDS_RECHECK }
enum class PriceDisplayFormat { UNFORMATTED_INTEGER, VERIFIED_GROUPED_COMMA, VERIFIED_GROUPED_DOT }

data class RuleMatchResult(val status: RuleMatchStatus, val ruleId: String? = null, val reason: String)

object ListingRuleMatcher {
    fun evaluate(
        ruleSet: ListingRuleSet,
        listing: ExtractedListing,
        priceDisplayFormat: PriceDisplayFormat = PriceDisplayFormat.UNFORMATTED_INTEGER,
    ): RuleMatchResult {
        val weapon = listing.weaponName?.rawText?.let(ListingRuleRepository::normalizedIdentity)
        val variant = listing.skinVariant?.rawText?.let(ListingRuleRepository::normalizedIdentity)
        val rawPrice = listing.priceText?.rawText
        if (weapon.isNullOrBlank() || variant.isNullOrBlank() || rawPrice.isNullOrBlank()) {
            return RuleMatchResult(RuleMatchStatus.NEEDS_RECHECK, reason = "Weapon, full variant, or price is missing")
        }
        val price = parsePrice(rawPrice, priceDisplayFormat)
            ?: return RuleMatchResult(RuleMatchStatus.NEEDS_RECHECK, reason = "Price format is unverified or outside the supported range")
        val rule = ruleSet.rules.singleOrNull {
            ListingRuleRepository.identityKey(it.weapon, it.variant) == ListingRuleRepository.identityKey(weapon, variant)
        } ?: return RuleMatchResult(RuleMatchStatus.NO_MATCH, reason = "No exact weapon and variant rule")
        val matched = when (rule.price.operator) {
            PriceOperator.LT -> price < rule.price.value
            PriceOperator.LTE -> price <= rule.price.value
        }
        return if (matched) RuleMatchResult(RuleMatchStatus.MATCH, rule.id, "Price satisfies configured bound")
        else RuleMatchResult(RuleMatchStatus.NO_MATCH, rule.id, "Price does not satisfy configured bound")
    }

    internal fun parsePrice(rawPrice: String, format: PriceDisplayFormat): Long? {
        if (rawPrice.matches(Regex("[0-9]+"))) return rawPrice.toLongOrNull()
        val separator = when (format) {
            PriceDisplayFormat.UNFORMATTED_INTEGER -> return null
            PriceDisplayFormat.VERIFIED_GROUPED_COMMA -> ','
            PriceDisplayFormat.VERIFIED_GROUPED_DOT -> '.'
        }
        val pattern = if (separator == ',') Regex("(?:0|[1-9][0-9]{0,2})(?:,[0-9]{3})+")
        else Regex("(?:0|[1-9][0-9]{0,2})(?:\\.[0-9]{3})+")
        return rawPrice.takeIf(pattern::matches)?.filterNot { it == separator }?.toLongOrNull()
    }
}
