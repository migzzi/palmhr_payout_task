package com.payments.payout

import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.SendMessageRequest
import java.time.Instant

@Component
class PayoutEventPublisher(
    private val sqsClient: SqsClient,
    private val objectMapper: ObjectMapper,
    @Value("\${aws.sqs.payout-events-queue-url}") private val eventsQueueUrl: String,
    @Value("\${aws.sqs.payout-dlq-url:}") private val dlqUrl: String,
) {
    private val log = LoggerFactory.getLogger(PayoutEventPublisher::class.java)

    fun publishCreated(payout: Payout) {
        val event = mapOf(
            "eventType"  to "PAYOUT_CREATED",
            "payoutId"   to payout.id.toString(),
            "clientId"   to payout.clientId,
            "amount"     to payout.amount,
            "currency"   to payout.currency,
            "status"     to payout.status.name,
            "occurredAt" to payout.createdAt.toString(),
        )
        val body = objectMapper.writeValueAsString(event)

        val request = SendMessageRequest.builder()
            .queueUrl(eventsQueueUrl)
            .messageBody(body)
            .messageGroupId(payout.clientId)
            .messageDeduplicationId(payout.id.toString())
            .build()

        try {
            val result = sqsClient.sendMessage(request)
            log.debug("Event published [payoutId={}, messageId={}]", payout.id, result.messageId())
        } catch (ex: Exception) {
            log.error("Failed to publish SQS event for payout {}", payout.id, ex)
            // Fallback: send to DLQ so the event is not lost and can be manually replayed
            publishFailedToDlq(payout, "Publish to events queue failed", ex)
        }
    }

    
    fun publishFailedToDlq(payout: Payout, reason: String, cause: Throwable? = null) {
        if (dlqUrl.isBlank()) {
            log.warn("DLQ URL not configured; cannot publish failed event for payout {}", payout.id)
            return
        }
        val event = mapOf(
            "eventType"  to "PAYOUT_PROCESSING_FAILED",
            "payoutId"   to payout.id.toString(),
            "clientId"   to payout.clientId,
            "amount"     to payout.amount,
            "currency"   to payout.currency,
            "status"     to payout.status.name,
            "reason"     to reason,
            "cause"      to (cause?.message ?: ""),
            "occurredAt" to Instant.now().toString(),
        )
        val body = objectMapper.writeValueAsString(event)

        val request = SendMessageRequest.builder()
            .queueUrl(dlqUrl)
            .messageBody(body)
            .messageGroupId(payout.clientId)
            .messageDeduplicationId("${payout.id}-failed-${System.currentTimeMillis()}")
            .build()

        try {
            val result = sqsClient.sendMessage(request)
            log.info("Failed payout event sent to DLQ [payoutId={}, messageId={}]", payout.id, result.messageId())
        } catch (ex: Exception) {
            log.error("Failed to publish to DLQ for payout {}", payout.id, ex)
        }
    }
}
