package com.payments.payout

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import java.math.BigDecimal


@RestController
@RequestMapping("/v1/payouts")
class PayoutController(private val payoutService: PayoutService) {

    @PostMapping
    fun createPayout(
        @RequestHeader("X-Idempotency-Key") @NotBlank idempotencyKey: String,
        @RequestHeader("X-Client-Id") @NotBlank clientId: String,
        @Valid @RequestBody request: PayoutRequestDto,
    ): ResponseEntity<PayoutResponseDto> {

        val serviceRequest = CreatePayoutRequest(
            recipientId = request.recipientId,
            amount      = request.amount,
            currency    = request.currency,
            reference   = request.reference,
            metadata    = request.metadata,
        )

        val result = payoutService.createPayout(serviceRequest, idempotencyKey, clientId)

        val status = when (result.responseType) {
            PayoutResponseType.CREATED  -> HttpStatus.CREATED
            PayoutResponseType.EXISTING -> HttpStatus.OK
        }

        return ResponseEntity
            .status(status)
            .header("X-Idempotency-Result", result.responseType.name)
            .body(PayoutResponseDto.fromPayout(result.payout, result.responseType))
    }
}

