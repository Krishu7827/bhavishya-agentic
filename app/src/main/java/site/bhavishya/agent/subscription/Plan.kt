package site.bhavishya.agent.subscription

data class Plan(
    val id: String,
    val name: String,
    val displayName: String,
    val razorpayPlanId: String?,
    /** Google Play subscription product id (null for the free trial). */
    val playProductId: String?,
    val price: Int,
    val currency: String,
    val period: String,
    val durationDays: Int?,
    val features: List<String>,
    val isFree: Boolean
) {
    val priceDisplay: String
        get() = if (isFree) "FREE" else "₹$price"
    
    val periodDisplay: String
        get() = when (period) {
            "free" -> "1 Day Trial"
            "monthly" -> "/month"
            "biannually" -> "/6 months"
            "annually" -> "/year"
            else -> ""
        }
}
