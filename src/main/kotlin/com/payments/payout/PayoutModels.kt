package com.payments.payout

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

enum class PayoutStatus {
    PENDING, PROCESSING, COMPLETED, FAILED
}

data class Payout(
    val id: UUID,
    val idempotencyKey: String,
    val clientId: String,
    val recipientId: String,
    val amount: BigDecimal,
    val currency: String,
    val status: PayoutStatus,
    val reference: String?,
    val metadata: Map<String, Any>?,
    val createdAt: Instant,
    val updatedAt: Instant,
)
