package com.payments.payout

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import java.math.BigDecimal

data class PayoutRequestDto(
    @field:NotBlank
    val recipientId: String,

    @field:NotNull @field:Positive
    val amount: BigDecimal,

    @field:NotBlank
    val currency: String,

    val reference: String? = null,

    val metadata: Map<String, Any>? = null,
)


data class PayoutResponseDto(
    val id: String,
    val idempotencyKey: String,
    val clientId: String,
    val recipientId: String,
    val amount: BigDecimal,
    val currency: String,
    val status: String,
    val reference: String?,
    val metadata: Map<String, Any>?,
    val createdAt: String,
    val updatedAt: String,
    val responseType: String,
) {
    companion object {
        fun fromPayout(payout: Payout, responseType: PayoutResponseType) = PayoutResponseDto(
            id             = payout.id.toString(),
            idempotencyKey = payout.idempotencyKey,
            clientId       = payout.clientId,
            recipientId    = payout.recipientId,
            amount         = payout.amount,
            currency       = payout.currency,
            status         = payout.status.name,
            reference      = payout.reference,
            metadata       = payout.metadata,
            createdAt      = payout.createdAt.toString(),
            updatedAt      = payout.updatedAt.toString(),
            responseType   = responseType.name,
        )
    }
}


data class CreatePayoutCommand(
    val commandType: String = "CREATE_PAYOUT",
    val idempotencyKey: String,
    val clientId: String,
    val recipientId: String,
    val amount: java.math.BigDecimal,
    val currency: String,
    val reference: String? = null,
    val metadata: Map<String, Any>? = null,
)

data class CreatePayoutRequest(
    val recipientId: String,
    val amount: BigDecimal,
    val currency: String,
    val reference: String? = null,
    val metadata: Map<String, Any>? = null,
)


enum class PayoutResponseType { CREATED, EXISTING }

data class CreatePayoutResponse(
    val payout: Payout,
    val responseType: PayoutResponseType,
)
