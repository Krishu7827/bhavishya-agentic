package site.bhavishya.agent.subscription

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import site.bhavishya.agent.utils.XLog
import kotlin.coroutines.resume

/**
 * Google Play Billing for the paid plans. The app only starts the purchase; the server checks
 * every purchase token with Google, acknowledges it and decides what the user gets
 * (POST /subscription/play/verify). Nothing here grants access by itself.
 */
object PlayBilling : PurchasesUpdatedListener {

    private const val TAG = "PlayBilling"

    sealed class Update {
        data class Purchased(val purchases: List<Purchase>) : Update()
        data class Pending(val purchases: List<Purchase>) : Update()
        object Cancelled : Update()
        data class Failed(val code: Int, val message: String) : Update()
    }

    private val _updates = MutableSharedFlow<Update>(extraBufferCapacity = 8)
    /** Results of purchase flows (collect while the Plans screen is open). */
    val updates: SharedFlow<Update> = _updates

    @Volatile private var client: BillingClient? = null

    private fun client(context: Context): BillingClient = client ?: synchronized(this) {
        client ?: BillingClient.newBuilder(context.applicationContext)
            .setListener(this)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
            .also { client = it }
    }

    /** Connects to the Play Store's billing service. False if Play is missing, signed out or too old. */
    suspend fun connect(context: Context): Boolean {
        val c = client(context)
        if (c.isReady) return true
        return withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine<Boolean> { cont ->
                c.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        XLog.i(TAG, "setup: ${result.responseCode} ${result.debugMessage}")
                        if (cont.isActive) cont.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                    }
                    override fun onBillingServiceDisconnected() {
                        XLog.w(TAG, "billing service disconnected")
                        if (cont.isActive) cont.resume(false)
                    }
                })
            }
        } ?: false
    }

    /** Subscription details (price, offers) from Play, by product id. Empty if unavailable. */
    suspend fun productDetails(context: Context, productIds: List<String>): Map<String, ProductDetails> {
        if (productIds.isEmpty() || !connect(context)) return emptyMap()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productIds.map {
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(it)
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            })
            .build()
        return withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<Map<String, ProductDetails>> { cont ->
                client(context).queryProductDetailsAsync(params) { result, details ->
                    val map = if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        details.productDetailsList.associateBy { it.productId }
                    } else {
                        XLog.w(TAG, "productDetails: ${result.responseCode} ${result.debugMessage}")
                        emptyMap()
                    }
                    if (cont.isActive) cont.resume(map)
                }
            }
        } ?: emptyMap()
    }

    /** The base-plan offer (no intro offer), so the price shown equals the price charged. */
    private fun basePlanOffer(details: ProductDetails): ProductDetails.SubscriptionOfferDetails? {
        val offers = details.subscriptionOfferDetails ?: return null
        return offers.firstOrNull { it.offerId == null } ?: offers.firstOrNull()
    }

    /** Play's own formatted price for the base plan (e.g. "₹599.00"), if loaded. */
    fun formattedPrice(details: ProductDetails?): String? =
        details?.let { basePlanOffer(it) }?.pricingPhases?.pricingPhaseList?.lastOrNull()?.formattedPrice

    /**
     * Opens Google Play's purchase sheet. [oldPurchaseToken] switches an existing Play plan
     * (upgrade): paid now, unused days of the old plan carried over by Google.
     */
    fun launch(activity: Activity, details: ProductDetails, accountId: String?, oldPurchaseToken: String?): BillingResult {
        val offer = basePlanOffer(details)
            ?: return BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.ITEM_UNAVAILABLE)
                .setDebugMessage("No base plan for ${details.productId}")
                .build()
        val product = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .setOfferToken(offer.offerToken)
            .build()
        val builder = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product))
        if (!accountId.isNullOrBlank()) builder.setObfuscatedAccountId(accountId)
        if (!oldPurchaseToken.isNullOrBlank()) {
            builder.setSubscriptionUpdateParams(
                BillingFlowParams.SubscriptionUpdateParams.newBuilder()
                    .setOldPurchaseToken(oldPurchaseToken)
                    .setSubscriptionReplacementMode(
                        BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.CHARGE_FULL_PRICE
                    )
                    .build()
            )
        }
        return client(activity).launchBillingFlow(activity, builder.build())
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        XLog.i(TAG, "purchasesUpdated: ${result.responseCode} n=${purchases?.size ?: 0}")
        val update = when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val list = purchases.orEmpty()
                val done = list.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                val pending = list.filter { it.purchaseState == Purchase.PurchaseState.PENDING }
                when {
                    done.isNotEmpty() -> Update.Purchased(done)
                    pending.isNotEmpty() -> Update.Pending(pending)
                    else -> Update.Failed(result.responseCode, "No purchase returned")
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> Update.Cancelled
            else -> Update.Failed(result.responseCode, result.debugMessage)
        }
        _updates.tryEmit(update)
    }

    /** Active subscriptions Play knows about on this device's Google account. */
    suspend fun activePurchases(context: Context): List<Purchase> {
        if (!connect(context)) return emptyList()
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
        return withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<List<Purchase>> { cont ->
                client(context).queryPurchasesAsync(params) { result, list ->
                    if (cont.isActive) cont.resume(if (result.responseCode == BillingClient.BillingResponseCode.OK) list else emptyList())
                }
            }
        } ?: emptyList()
    }

    /**
     * Sends purchases that are paid but not yet acknowledged to the server (the app may have
     * died right after paying). Google refunds unacknowledged purchases after 3 days.
     * Returns the latest server status if anything was confirmed.
     */
    suspend fun confirmUnacknowledged(context: Context): SubscriptionStatus? {
        var latest: SubscriptionStatus? = null
        for (purchase in activePurchases(context)) {
            if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED || purchase.isAcknowledged) continue
            val productId = purchase.products.firstOrNull() ?: continue
            latest = runCatching {
                PremiumManager.authed(context) { api, token -> api.verifyPlayPurchase(token, purchase.purchaseToken, productId) }
            }.onFailure { XLog.e(TAG, "confirm failed", it) }.getOrNull() ?: latest
        }
        latest?.let(PremiumManager::cache)
        return latest
    }

    /** Google Play's subscription page for this app (manage, change card, cancel). */
    fun manageUrl(context: Context, productId: String?): String {
        val base = "https://play.google.com/store/account/subscriptions?package=${context.packageName}"
        return if (productId.isNullOrBlank()) base else "$base&sku=$productId"
    }
}
