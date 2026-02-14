package com.payments.payout

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.SendMessageRequest
import com.fasterxml.jackson.databind.ObjectMapper

@Component
class PayoutEventPublisher(
    private val sqsClient: SqsClient,
    private val objectMapper: ObjectMapper,
    @Value("\${aws.sqs.payout-queue-url}") private val queueUrl: String,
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
            .queueUrl(queueUrl)
            .messageBody(body)
            .messageGroupId(payout.clientId)
            .messageDeduplicationId(payout.id.toString())
            .build()

        try {
            val result = sqsClient.sendMessage(request)
            log.debug("Event published [payoutId={}, messageId={}]", payout.id, result.messageId())
        } catch (ex: Exception) {
            // Non-fatal: payout DB record is already committed. The event can be
            // replayed from the DB if needed. don't roll back. (Or better use outbox)
            log.error("Failed to publish SQS event for payout {}", payout.id, ex)
        }
    }
}
