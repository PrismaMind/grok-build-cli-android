package ai.grokbuild.phone.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubscriptionUsageTest {
    @Test
    fun percentInRangeIsShown() {
        assertEquals(4, subscriptionUsagePercent(JSONObject("""{"usagePercent":4}""")))
        assertEquals(0, subscriptionUsagePercent(JSONObject("""{"usagePercent":0}""")))
        assertEquals(100, subscriptionUsagePercent(JSONObject("""{"usagePercent":100}""")))
    }

    @Test
    fun missingOrImpossiblePercentStaysHidden() {
        assertNull(subscriptionUsagePercent(JSONObject("{}")))
        assertNull(subscriptionUsagePercent(JSONObject("""{"usagePercent":null}""")))
        assertNull(subscriptionUsagePercent(JSONObject("""{"usagePercent":-1}""")))
        assertNull(subscriptionUsagePercent(JSONObject("""{"usagePercent":101}""")))
    }
}
