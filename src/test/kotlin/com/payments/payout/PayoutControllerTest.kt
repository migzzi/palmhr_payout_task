package com.payments.payout

import com.fasterxml.jackson.databind.ObjectMapper
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@WebMvcTest(PayoutController::class)
class PayoutControllerTest {

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var objectMapper: ObjectMapper
    @Autowired lateinit var payoutService: PayoutService

    @TestConfiguration
    class MockConfig {
        @Bean fun payoutService(): PayoutService = mockk<PayoutService>()
    }

    private val samplePayout = Payout(
        id             = UUID.fromString("11111111-1111-1111-1111-111111111111"),
        idempotencyKey = "test-idem-key",
        clientId       = "client-1",
        recipientId    = "recip-1",
        amount         = BigDecimal("50.00"),
        currency       = "USD",
        status         = PayoutStatus.PENDING,
        reference      = null,
        metadata       = null,
        createdAt      = Instant.parse("2024-01-01T00:00:00Z"),
        updatedAt      = Instant.parse("2024-01-01T00:00:00Z"),
    )

    @Test
    fun `POST creates payout and returns 201`() {
        every {
            payoutService.createPayout(any<CreatePayoutRequest>(), "test-idem-key", "client-1")
        } returns CreatePayoutResponse(samplePayout, PayoutResponseType.CREATED)

        val body = mapOf(
            "recipientId" to "recip-1",
            "amount"      to "50.00",
            "currency"    to "USD",
        )

        mvc.post("/v1/payouts") {
            header("X-Idempotency-Key", "test-idem-key")
            header("X-Client-Id", "client-1")
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(body)
        }.andExpect {
            status { isCreated() }
            jsonPath("$.id") { value("11111111-1111-1111-1111-111111111111") }
            jsonPath("$.responseType") { value("CREATED") }
            header { string("X-Idempotency-Result", "CREATED") }
        }
    }

    @Test
    fun `POST with existing idempotency key returns 200`() {
        every {
            payoutService.createPayout(any<CreatePayoutRequest>(), "test-idem-key", "client-1")
        } returns CreatePayoutResponse(samplePayout, PayoutResponseType.EXISTING)

        val body = mapOf(
            "recipientId" to "recip-1",
            "amount"      to "50.00",
            "currency"    to "USD",
        )

        mvc.post("/v1/payouts") {
            header("X-Idempotency-Key", "test-idem-key")
            header("X-Client-Id", "client-1")
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(body)
        }.andExpect {
            status { isOk() }
            jsonPath("$.responseType") { value("EXISTING") }
            header { string("X-Idempotency-Result", "EXISTING") }
        }
    }

    @Test
    fun `POST without idempotency key header returns 400`() {
        mvc.post("/v1/payouts") {
            header("X-Client-Id", "client-1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"recipientId":"r1","amount":"10.00","currency":"USD"}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST with missing required body field returns 400`() {
        mvc.post("/v1/payouts") {
            header("X-Idempotency-Key", "key-1")
            header("X-Client-Id", "client-1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"amount":"10.00","currency":"USD"}"""  // missing recipientId
        }.andExpect {
            status { isBadRequest() }
        }
    }
}
