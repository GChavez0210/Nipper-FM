package app.openradio.ui.settings

import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupporterEntitlementTest {
    private val purchase = SupporterPurchase(
        products = listOf(SUPPORTER_PRODUCT_ID),
        token = "purchase-token",
        purchased = true,
        pending = false,
        acknowledged = false,
        verified = true,
    )

    @Test fun emptySnapshotRevokesEntitlementAfterRefund() = runBlocking {
        assertEquals(SupporterStatus.NotOwned, reconcileSupporter(emptyList()) { error("Unexpected acknowledgment") })
    }

    @Test fun unrelatedOrUnverifiedPurchasesAreIgnored() = runBlocking {
        val purchases = listOf(
            purchase.copy(products = listOf("other")),
            purchase.copy(verified = false, acknowledged = true),
            purchase.copy(token = "", acknowledged = true),
        )
        assertEquals(SupporterStatus.NotOwned, reconcileSupporter(purchases) { error("Unexpected acknowledgment") })
    }

    @Test fun pendingPurchaseDoesNotGrantOrAcknowledge() = runBlocking {
        val purchases = listOf(purchase.copy(purchased = false, pending = true))
        assertEquals(SupporterStatus.Pending, reconcileSupporter(purchases) { error("Unexpected acknowledgment") })
    }

    @Test fun verifiedAcknowledgedPurchaseRestoresFromPlay() = runBlocking {
        val purchases = listOf(purchase.copy(acknowledged = true))
        assertEquals(SupporterStatus.Owned, reconcileSupporter(purchases) { error("Already acknowledged") })
    }

    @Test fun verifiedPurchaseGrantsOnlyAfterAcknowledgmentSucceeds() = runBlocking {
        var calls = 0
        val status = reconcileSupporter(listOf(purchase, purchase)) { token ->
            assertEquals(purchase.token, token)
            calls++
            true
        }
        assertEquals(1, calls)
        assertEquals(SupporterStatus.Owned, status)
    }

    @Test fun failedAcknowledgmentGrantsNothingAndCanRetry() = runBlocking {
        val purchases = listOf(purchase)
        assertEquals(SupporterStatus.Confirming, reconcileSupporter(purchases) { false })
        assertEquals(SupporterStatus.Owned, reconcileSupporter(purchases) { true })
    }

    @Test fun rsaVerificationRejectsTamperingAndMissingConfiguration() {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val encoder = Base64.getEncoder()
        val key = decodePlayBillingKey(encoder.encodeToString(keys.public.encoded))
        assertNotNull(key)
        assertNull(decodePlayBillingKey(""))
        val payload = """{"productId":"supporter","purchaseToken":"purchase-token"}"""
        val signature = Signature.getInstance("SHA1withRSA").run {
            initSign(keys.private)
            update(payload.toByteArray(Charsets.UTF_8))
            encoder.encodeToString(sign())
        }
        assertTrue(verifyPlayPurchase(checkNotNull(key), payload, signature))
        assertFalse(verifyPlayPurchase(key, payload.replace("supporter", "other"), signature))
        assertFalse(verifyPlayPurchase(key, payload, "invalid-signature"))
    }
}
