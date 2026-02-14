package com.payments.payout

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.core.namedparam.SqlParameterSource
import java.math.BigDecimal
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

class PayoutServiceTest {

    private val jdbc      = mockk<NamedParameterJdbcTemplate>()
    private val publisher = mockk<PayoutEventPublisher>(relaxed = true)
    private val service   = PayoutService(jdbc, publisher)

    private val clientId       = "client-42"
    private val idempotencyKey = "idem-key-abc"
    private val request = CreatePayoutRequest(
        recipientId = "recip-1",
        amount      = BigDecimal("100.00"),
        currency    = "USD",
    )

    private fun fakePayout(id: UUID = UUID.randomUUID()) = Payout(
        id             = id,
        idempotencyKey = idempotencyKey,
        clientId       = clientId,
        recipientId    = request.recipientId,
        amount         = request.amount,
        currency       = request.currency,
        status         = PayoutStatus.PENDING,
        reference      = null,
        metadata       = null,
        createdAt      = Instant.now(),
        updatedAt      = Instant.now(),
    )

    // -------------------------------------------------------------------------
    // Happy path: first call creates the payout
    // -------------------------------------------------------------------------
    @Test
    fun `first call inserts and returns CREATED`() {
        val payout = fakePayout()
        val rowMapperSlot = slot<RowMapper<Payout>>()
        every {
            jdbc.queryForObject(any<String>(), any<SqlParameterSource>(), capture(rowMapperSlot))
        } returns payout

        val response = service.createPayout(request, idempotencyKey, clientId)

        assertEquals(PayoutResponseType.CREATED, response.responseType)
        assertEquals(payout.id, response.payout.id)
        verify(exactly = 1) { publisher.publishCreated(payout) }
    }

    // -------------------------------------------------------------------------
    // Retry path: duplicate key returns existing payout without a new insert
    // -------------------------------------------------------------------------
    @Test
    fun `concurrent retry returns EXISTING payout without duplicate`() {
        val existingPayout = fakePayout()

        // Simulate unique constraint violation on INSERT
        val sqlEx = SQLException("duplicate key value", "23505")
        val divEx = DataIntegrityViolationException("unique violation", sqlEx)
        val insertRowMapperSlot = slot<RowMapper<Payout>>()
        every {
            jdbc.queryForObject(any<String>(), any<SqlParameterSource>(), capture(insertRowMapperSlot))
        } throws divEx

        // SELECT path returns the existing row
        val selectRowMapperSlot = slot<RowMapper<Payout>>()
        every {
            jdbc.query(any<String>(), any<SqlParameterSource>(), capture(selectRowMapperSlot))
        } returns listOf(existingPayout)

        val response = service.createPayout(request, idempotencyKey, clientId)

        assertEquals(PayoutResponseType.EXISTING, response.responseType)
        assertEquals(existingPayout.id, response.payout.id)
        // SQS event must NOT be published again for the existing payout
        verify(exactly = 0) { publisher.publishCreated(any<Payout>()) }
    }

    // -------------------------------------------------------------------------
    // Non-unique constraint violations must NOT be silently swallowed
    // -------------------------------------------------------------------------
    @Test
    fun `non-unique constraint violation is re-thrown`() {
        val sqlEx = SQLException("check constraint violated", "23514")
        val divEx = DataIntegrityViolationException("check violation", sqlEx)
        val rowMapperSlot = slot<RowMapper<Payout>>()
        every {
            jdbc.queryForObject(any<String>(), any<SqlParameterSource>(), capture(rowMapperSlot))
        } throws divEx

        assertThrows<DataIntegrityViolationException> {
            service.createPayout(request, idempotencyKey, clientId)
        }
    }

    // -------------------------------------------------------------------------
    // Input validation
    // -------------------------------------------------------------------------
    @Test
    fun `blank idempotencyKey is rejected`() {
        assertThrows<IllegalArgumentException> {
            service.createPayout(request, "  ", clientId)
        }
    }

    @Test
    fun `blank clientId is rejected`() {
        assertThrows<IllegalArgumentException> {
            service.createPayout(request, idempotencyKey, "")
        }
    }

    @Test
    fun `zero amount is rejected`() {
        assertThrows<IllegalArgumentException> {
            service.createPayout(request.copy(amount = BigDecimal.ZERO), idempotencyKey, clientId)
        }
    }

    @Test
    fun `negative amount is rejected`() {
        assertThrows<IllegalArgumentException> {
            service.createPayout(request.copy(amount = BigDecimal("-1")), idempotencyKey, clientId)
        }
    }
}
