package app.openradio.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.openradio.BuildConfig
import app.openradio.R
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Google Play "Nipper Fan" badge. While [BuildConfig.SUPPORTER_BADGE_ENABLED] is false, nothing
 * renders, no billing connection is opened, and no reconciliation work is scheduled.
 */
internal object SupporterBadge {
    private val enabled get() = BuildConfig.SUPPORTER_BADGE_ENABLED
    private var billing: SupporterBilling? = null

    private fun store(context: Context): SupporterBilling =
        billing ?: SupporterBilling(context.applicationContext).also { billing = it }

    fun refresh(context: Context) {
        if (!enabled) return
        store(context).onResume()
    }

    suspend fun reconcileInBackground(context: Context): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!enabled) return@withContext true
        val billing = store(context)
        !billing.configured || billing.reconcileInBackground()
    }

    @Composable
    fun NowPlayingBadge() {
        if (!enabled) return
        val context = LocalContext.current
        val billing = remember(context) { store(context) }
        val state by billing.state.collectAsStateWithLifecycle()
        if (state.status == SupporterStatus.Owned) {
            NipperFanBadge(Modifier.padding(bottom = 10.dp))
        }
    }

    @Composable
    fun AboutSection() {
        if (!enabled) return
        val context = LocalContext.current
        val billing = remember(context) { store(context) }
        val state by billing.state.collectAsStateWithLifecycle()
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state.status) {
                SupporterStatus.Owned -> NipperFanBadge()
                SupporterStatus.Pending -> Text(stringResource(R.string.supporter_pending))
                SupporterStatus.Confirming -> Text(stringResource(R.string.supporter_confirming))
                SupporterStatus.NotOwned -> {
                    val offer = state.offer
                    if (offer != null) {
                        Text(stringResource(R.string.supporter_description), textAlign = TextAlign.Center)
                        Text(stringResource(R.string.supporter_price, offer.details.formattedPrice))
                        val activity = context.findActivity()
                        Button(
                            onClick = { activity?.let(billing::purchase) },
                            enabled = activity != null && !state.checkoutInProgress,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.supporter_purchase))
                        }
                    } else {
                        Text(stringResource(
                            if (state.loading) R.string.supporter_loading else R.string.supporter_unavailable,
                        ), textAlign = TextAlign.Center)
                        if (!state.loading && billing.configured) {
                            TextButton(
                                onClick = billing::refresh,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.supporter_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

class SupporterPurchaseWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (SupporterBadge.reconcileInBackground(applicationContext)) Result.success()
        else Result.retry()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private data class SupporterOffer(
    val product: ProductDetails,
    val details: ProductDetails.OneTimePurchaseOfferDetails,
)

private data class SupporterBillingState(
    val status: SupporterStatus = SupporterStatus.NotOwned,
    val offer: SupporterOffer? = null,
    val loading: Boolean = true,
    val checkoutInProgress: Boolean = false,
)

private class SupporterBilling(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val key = decodePlayBillingKey(BuildConfig.PLAY_BILLING_PUBLIC_KEY)
    val configured: Boolean get() = key != null
    val state = MutableStateFlow(SupporterBillingState(loading = configured))
    private val refreshes = Channel<Unit>(Channel.CONFLATED)
    private val reconciliation = Mutex()
    private var retry: Job? = null
    private var awaitingConfirmation = false

    private val client by lazy {
        BillingClient.newBuilder(context)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .setListener { result, purchases ->
                scope.launch {
                    state.update { it.copy(checkoutInProgress = false) }
                    if (result.responseCode == BillingResponseCode.OK) {
                        awaitingConfirmation = awaitingConfirmation ||
                            purchases.orEmpty().any { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                        refresh()
                    } else if (result.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED) {
                        refresh()
                    } else if (result.responseCode != BillingResponseCode.USER_CANCELED) {
                        state.update { it.copy(offer = null, loading = false) }
                    }
                }
            }
            .build()
    }

    init {
        scope.launch {
            for (request in refreshes) {
                reconciliation.withLock { refreshFromPlay(background = false) }
            }
        }
    }

    fun onResume() {
        state.update { it.copy(checkoutInProgress = false) }
        refresh()
    }

    fun refresh() {
        if (configured) refreshes.trySend(Unit)
    }

    fun purchase(activity: Activity) {
        val current = state.value
        val offer = current.offer ?: return
        if (current.checkoutInProgress || current.status != SupporterStatus.NotOwned) return
        val product = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(offer.product)
            .apply { offer.details.offerToken?.let(::setOfferToken) }
            .build()
        state.update { it.copy(checkoutInProgress = true) }
        val result = client.launchBillingFlow(
            activity,
            BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product)).build(),
        )
        if (result.responseCode == BillingResponseCode.OK) {
            enqueueReconciliation()
        } else {
            state.update { it.copy(checkoutInProgress = false, offer = null) }
            if (result.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED) refresh()
        }
    }

    suspend fun reconcileInBackground(): Boolean =
        reconciliation.withLock { refreshFromPlay(background = true) }

    private suspend fun refreshFromPlay(background: Boolean): Boolean {
        if (!background) state.update { it.copy(loading = true, offer = null) }
        val purchases = if (connect()) queryOwnership() else null
        if (purchases == null) {
            if (!background) {
                state.update { it.copy(loading = false) }
                scheduleRetry()
            }
            return false
        }

        val status = reconcileSupporter(purchases.map(::toSupporterPurchase), ::acknowledge)
        val settled = status != SupporterStatus.Confirming && status != SupporterStatus.Pending
        awaitingConfirmation = status == SupporterStatus.Confirming
        val offer = if (!background && status == SupporterStatus.NotOwned) queryOffer() else null
        state.update {
            it.copy(
                status = status,
                offer = if (background && status == SupporterStatus.NotOwned) it.offer else offer,
                loading = false,
            )
        }
        if (!background) {
            if (!settled) enqueueReconciliation()
            scheduleRetry()
        }
        return settled
    }

    private fun enqueueReconciliation() {
        val request = OneTimeWorkRequestBuilder<SupporterPurchaseWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "supporter_purchase_reconciliation", ExistingWorkPolicy.KEEP, request,
        )
    }

    private fun scheduleRetry() {
        retry?.cancel()
        retry = if (awaitingConfirmation) scope.launch {
            delay(30_000)
            refresh()
        } else null
    }

    private fun toSupporterPurchase(purchase: Purchase): SupporterPurchase {
        val verified = key?.let { publicKey ->
            verifyPlayPurchase(publicKey, purchase.originalJson, purchase.signature) &&
                runCatching { JSONObject(purchase.originalJson).getString("packageName") == context.packageName }
                    .getOrDefault(false)
        } ?: false
        return SupporterPurchase(
            products = purchase.products,
            token = purchase.purchaseToken,
            purchased = purchase.purchaseState == Purchase.PurchaseState.PURCHASED,
            pending = purchase.purchaseState == Purchase.PurchaseState.PENDING,
            acknowledged = purchase.isAcknowledged,
            verified = verified,
        )
    }

    private suspend fun connect(): Boolean {
        if (client.isReady) return true
        return awaitBilling { finish ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    finish(result.responseCode == BillingResponseCode.OK)
                }

                override fun onBillingServiceDisconnected() = Unit
            })
        } == true
    }

    private suspend fun queryOwnership(): List<Purchase>? = awaitBilling { finish ->
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchases ->
            finish(purchases.takeIf { result.responseCode == BillingResponseCode.OK })
        }
    }

    private suspend fun queryOffer(): SupporterOffer? = awaitBilling { finish ->
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(SUPPORTER_PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()
        client.queryProductDetailsAsync(params) { result, products ->
            val item = products.productDetailsList.singleOrNull {
                it.productId == SUPPORTER_PRODUCT_ID
            }?.takeIf { result.responseCode == BillingResponseCode.OK }
            val buy = item?.oneTimePurchaseOfferDetailsList?.firstOrNull {
                it.rentalDetails == null && it.preorderDetails == null
            }
            finish(if (item != null && buy != null) SupporterOffer(item, buy) else null)
        }
    }

    private suspend fun acknowledge(token: String): Boolean = awaitBilling { finish ->
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        client.acknowledgePurchase(params) { result ->
            finish(result.responseCode == BillingResponseCode.OK)
        }
    } == true

    private suspend fun <T> awaitBilling(request: ((T) -> Unit) -> Unit): T? =
        withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { continuation ->
                request { value -> if (continuation.isActive) continuation.resume(value) }
            }
        }
}
