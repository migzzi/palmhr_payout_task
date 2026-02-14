package com.payments.payout

import io.awspring.cloud.sqs.annotation.SqsListener
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.stereotype.Component

@Component
@ConditionalOnExpression("\${payout.consumer.enabled:true} && '\${aws.sqs.payout-queue-url:}'.length() > 0")
class PayoutCommandConsumer(
    private val payoutService: PayoutService,
) {
    private val log = LoggerFactory.getLogger(PayoutCommandConsumer::class.java)

    @SqsListener("\${aws.sqs.payout-queue-url}")
    fun processPayoutCommand(command: CreatePayoutCommand) {
        if (command.commandType != "CREATE_PAYOUT") {
            log.warn("Unknown command type: {}", command.commandType)
            return
        }

        val request = CreatePayoutRequest(
            recipientId = command.recipientId,
            amount = command.amount,
            currency = command.currency,
            reference = command.reference,
            metadata = command.metadata,
        )

        val result = payoutService.createPayout(
            request = request,
            idempotencyKey = command.idempotencyKey,
            clientId = command.clientId,
        )

        log.info(
            "Processed payout command [payoutId={}, responseType={}]",
            result.payout.id,
            result.responseType,
        )
    }
}
