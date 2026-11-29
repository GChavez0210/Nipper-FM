package app.openradio.ui.settings

import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal const val SUPPORTER_PRODUCT_ID = "supporter"

internal enum class SupporterStatus { NotOwned, Pending, Confirming, Owned }

internal data class SupporterPurchase(
    val products: List<String>,
    val token: String,
    val purchased: Boolean,
    val pending: Boolean,
    val acknowledged: Boolean,
    val verified: Boolean,
)

internal suspend fun reconcileSupporter(
    purchases: List<SupporterPurchase>,
    acknowledge: suspend (String) -> Boolean,
): SupporterStatus {
    val relevant = purchases.filter {
        it.verified && it.token.isNotBlank() && SUPPORTER_PRODUCT_ID in it.products
    }
    val completed = relevant.filter { it.purchased }
    if (completed.any { it.acknowledged }) return SupporterStatus.Owned
    if (completed.isNotEmpty()) {
        return if (completed.anyAcknowledgedBy(acknowledge)) SupporterStatus.Owned
        else SupporterStatus.Confirming
    }
    return if (relevant.any { it.pending }) SupporterStatus.Pending else SupporterStatus.NotOwned
}

private suspend fun List<SupporterPurchase>.anyAcknowledgedBy(
    acknowledge: suspend (String) -> Boolean,
): Boolean {
    for (purchase in distinctBy { it.token }) {
        if (acknowledge(purchase.token)) return true
    }
    return false
}

internal fun decodePlayBillingKey(encoded: String): PublicKey? = runCatching {
    val bytes = Base64.getDecoder().decode(encoded)
    KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes))
}.getOrNull()

internal fun verifyPlayPurchase(key: PublicKey, json: String, signature: String): Boolean = runCatching {
    // Play signs the purchase payload with its RSA licensing key.
    Signature.getInstance("SHA1withRSA").run {
        initVerify(key)
        update(json.toByteArray(Charsets.UTF_8))
        verify(Base64.getDecoder().decode(signature))
    }
}.getOrDefault(false)
