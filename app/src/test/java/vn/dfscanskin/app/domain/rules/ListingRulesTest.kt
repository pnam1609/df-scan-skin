package vn.dfscanskin.app.domain.rules

import org.junit.Assert.*
import org.junit.Test
import vn.dfscanskin.app.data.ai.ExtractedListing
import vn.dfscanskin.app.data.ai.ObservedText

class ListingRulesTest {
    @Test fun parsesStrictRulesAndPreservesGradeAsOpaqueVariant() {
        val rules = ListingRuleRepository.parseRules(sampleRules)
        assertEquals(2, rules.rules.size)
        assertEquals("Superior | C", rules.rules[0].variant)
        assertEquals(PriceOperator.LT, rules.rules[0].price.operator)
        assertEquals(PriceOperator.LTE, rules.rules[1].price.operator)
    }

    @Test fun rejectsUnknownFieldsOperatorsDuplicateIdsAndDuplicatePairs() {
        assertInvalid(sampleRules.replace("\"version\":1", "\"version\":1,\"extra\":true"))
        assertInvalid(sampleRules.replace("\"op\":\"LT\"", "\"op\":\"LESS_THAN\""))
        assertInvalid(sampleRules.replace("\"m7-s\"", "\"m7-c\""))
        assertInvalid(sampleRules.replace("\"Superior | S\"", "\"Superior | C\""))
        assertInvalid("""{"version":1,"rules":[{"id":"r","weapon":"M7","variant":"V","price":{"op":"LT","value":0}}]}""")
        assertInvalid("""{"version":1,"rules":[{"id":"r","weapon":"M7","variant":"V","price":{"op":"LT","value":2.5}}]}""")
    }

    @Test fun matchesOnlyExactWeaponAndFullVariantAtInclusiveAndExclusiveBoundaries() {
        val rules = ListingRuleRepository.parseRules(sampleRules)
        assertStatus(rules, listing("M7", "Superior | C", "2499"), RuleMatchStatus.MATCH)
        assertStatus(rules, listing("M7", "Superior | C", "0"), RuleMatchStatus.MATCH)
        assertStatus(rules, listing("M7", "Superior | C", "2500"), RuleMatchStatus.NO_MATCH)
        assertStatus(rules, listing("M7", "Superior | S", "9999"), RuleMatchStatus.MATCH)
        assertStatus(rules, listing("M7", "Superior | S", "10000"), RuleMatchStatus.MATCH)
        assertStatus(rules, listing("M7", "Superior | S", "10001"), RuleMatchStatus.NO_MATCH)
        assertStatus(rules, listing("M7", "Superior | C", "10000"), RuleMatchStatus.NO_MATCH)
        assertStatus(rules, listing("M7", "Superior | C", "2500"), RuleMatchStatus.NO_MATCH)
        assertStatus(rules, listing("M7", "Superior | S", "2500"), RuleMatchStatus.MATCH)
        assertStatus(rules, listing("M8", "Superior | S", "2000"), RuleMatchStatus.NO_MATCH)
        assertStatus(rules, listing("M7", "Superior", "1000"), RuleMatchStatus.NO_MATCH)
        assertStatus(rules, listing("M7", "Superior", "1000").copy(tierLabel = ObservedText("C", null)), RuleMatchStatus.NO_MATCH)
    }

    @Test fun missingOrAmbiguousPriceMustBeRechecked() {
        val rules = ListingRuleRepository.parseRules(sampleRules)
        assertStatus(rules, listing("M7", "Superior | C", null), RuleMatchStatus.NEEDS_RECHECK)
        assertStatus(rules, listing("M7", "Superior | C", "2,499"), RuleMatchStatus.NEEDS_RECHECK)
        assertStatus(rules, listing("M7", "Superior | C", "2.5k"), RuleMatchStatus.NEEDS_RECHECK)
    }

    @Test fun normalizesUnicodeAndWhitespaceButPreservesCaseAndGradeCharacters() {
        val rules = ListingRuleRepository.parseRules(sampleRules.replace("Superior | C", "Supériör | C"))
        assertStatus(rules, listing("M7", " Supe\u0301rio\u0308r  |  C ", "2499"), RuleMatchStatus.MATCH)
        assertStatus(rules, listing("m7", "Supériör | C", "2499"), RuleMatchStatus.NO_MATCH)
        assertStatus(rules, listing("M7", "Superior | S", "2499"), RuleMatchStatus.MATCH)
    }

    @Test fun structuredIdentityPairDoesNotCollideOnEmbeddedNul() {
        val rules = ListingRuleSet(1, listOf(
            ListingRule("first", "a\u0000b", "c", PriceLimit(PriceOperator.LT, 100)),
            ListingRule("second", "a", "b\u0000c", PriceLimit(PriceOperator.LT, 1)),
        ))
        val result = ListingRuleMatcher.evaluate(rules, listing("a\u0000b", "c", "50"))
        assertEquals(RuleMatchStatus.MATCH, result.status)
        assertEquals("first", result.ruleId)
    }

    @Test fun groupedSeparatorsRequireAnExplicitVerifiedFormat() {
        val rules = ListingRuleRepository.parseRules(sampleRules)
        assertStatus(rules, listing("M7", "Superior | C", "2,499"), RuleMatchStatus.NEEDS_RECHECK)
        assertStatus(rules, listing("M7", "Superior | C", "2,499"), RuleMatchStatus.MATCH, PriceDisplayFormat.VERIFIED_GROUPED_COMMA)
        assertStatus(rules, listing("M7", "Superior | C", "2,500"), RuleMatchStatus.NO_MATCH, PriceDisplayFormat.VERIFIED_GROUPED_COMMA)
        val dotRules = ListingRuleRepository.parseRules(sampleRules.replace("2500", "10000"))
        assertStatus(dotRules, listing("M7", "Superior | C", "20.500"), RuleMatchStatus.NEEDS_RECHECK)
        assertStatus(dotRules, listing("M7", "Superior | C", "20.500"), RuleMatchStatus.NO_MATCH, PriceDisplayFormat.VERIFIED_GROUPED_DOT)
        assertStatus(dotRules, listing("M7", "Superior | C", "20.500"), RuleMatchStatus.NEEDS_RECHECK, PriceDisplayFormat.VERIFIED_GROUPED_COMMA)
        assertStatus(rules, listing("M7", "Superior | C", "2,50"), RuleMatchStatus.NEEDS_RECHECK, PriceDisplayFormat.VERIFIED_GROUPED_COMMA)
        assertStatus(rules, listing("M7", "Superior | C", "9,999,999,999,999,999,999"), RuleMatchStatus.NEEDS_RECHECK, PriceDisplayFormat.VERIFIED_GROUPED_COMMA)
    }

    private fun listing(weapon: String?, variant: String?, price: String?): ExtractedListing = ExtractedListing(
        bounds = null,
        weaponName = weapon?.let { ObservedText(it, null) },
        skinVariant = variant?.let { ObservedText(it, null) },
        tierLabel = null,
        priceText = price?.let { ObservedText(it, null) },
    )

    private fun assertStatus(rules: ListingRuleSet, listing: ExtractedListing, status: RuleMatchStatus) {
        assertEquals(status, ListingRuleMatcher.evaluate(rules, listing).status)
    }

    private fun assertStatus(rules: ListingRuleSet, listing: ExtractedListing, status: RuleMatchStatus, format: PriceDisplayFormat) {
        assertEquals(status, ListingRuleMatcher.evaluate(rules, listing, format).status)
    }

    private fun assertInvalid(json: String) { assertThrows(InvalidListingRules::class.java) { ListingRuleRepository.parseRules(json) } }

    private companion object {
        val sampleRules = """{"version":1,"rules":[{"id":"m7-c","weapon":"M7","variant":"Superior | C","price":{"op":"LT","value":2500}},{"id":"m7-s","weapon":"M7","variant":"Superior | S","price":{"op":"LTE","value":10000}}]}"""
    }
}
