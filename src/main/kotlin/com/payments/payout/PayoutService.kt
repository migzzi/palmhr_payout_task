package com.payments.payout

import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID


@Service
class PayoutService(
    private val jdbc: NamedParameterJdbcTemplate,
    private val payoutEventPublisher: PayoutEventPublisher,
) {
    private val log = LoggerFactory.getLogger(PayoutService::class.java)

    private val PG_UNIQUE_VIOLATION_ERR_CODE = "23505"

    private val objectMapper = ObjectMapper()

    /**
     * Create a payout, or return the existing one if the idempotency key was
     * already used by this client.
     *
     * @param request        Payout details (recipient, amount, currency, …)
     * @param idempotencyKey Client-supplied key; must be unique per client per
     *                       logical operation (e.g. UUID v4 per payment attempt).
     * @param clientId       Identifies the calling system / tenant.
     * @return               [CreatePayoutResponse] with the payout and whether
     *                       it was newly created or already existed.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createPayout(
        request: CreatePayoutRequest,
        idempotencyKey: String,
        clientId: String,
    ): CreatePayoutResponse {

        require(idempotencyKey.isNotBlank()) { "idempotencyKey must not be blank" }
        require(clientId.isNotBlank()) { "clientId must not be blank" }
        require(request.amount > java.math.BigDecimal.ZERO) { "amount must be positive" }

        return try {
            val newPayout = insertPayout(request, idempotencyKey, clientId)
            log.info(
                "Payout created [id={}, client={}, idempotencyKey={}]",
                newPayout.id, clientId, idempotencyKey,
            )

            // Publish an async event for downstream processing (SQS)
            // NOTE: This shall be done using outbox pattern to ensure atomicity but
            // out of scope for now.
            payoutEventPublisher.publishCreated(newPayout)

            CreatePayoutResponse(newPayout, PayoutResponseType.CREATED)

        } catch (ex: DataIntegrityViolationException) {
            if (!isUniqueViolation(ex)) throw ex   // re-throw unrelated constraint errors

            // Idempotency hit: a row with this (client_id, idempotency_key)
            // already exists.  Fetch and return it without creating a duplicate.
            log.info(
                "Idempotency key already used — returning existing payout " +
                "[client={}, idempotencyKey={}]",
                clientId, idempotencyKey,
            )
            val existing = findByIdempotencyKey(idempotencyKey, clientId)
                ?: throw IllegalStateException(
                    "Unique constraint fired but row not found for " +
                    "client=$clientId key=$idempotencyKey — possible race condition!"
                )
            CreatePayoutResponse(existing, PayoutResponseType.EXISTING)
        }
    }

    private fun insertPayout(
        request: CreatePayoutRequest,
        idempotencyKey: String,
        clientId: String,
    ): Payout {
        val id = UUID.randomUUID()
        val sql = """
            INSERT INTO payouts (
                id, idempotency_key, client_id, recipient_id,
                amount, currency, status, reference, metadata
            ) VALUES (
                :id, :idempotencyKey, :clientId, :recipientId,
                :amount, :currency, 'PENDING', :reference, :metadata::jsonb
            )
            RETURNING *
        """.trimIndent()

        val params = MapSqlParameterSource()
            .addValue("id", id)
            .addValue("idempotencyKey", idempotencyKey)
            .addValue("clientId", clientId)
            .addValue("recipientId", request.recipientId)
            .addValue("amount", request.amount)
            .addValue("currency", request.currency)
            .addValue("reference", request.reference)
            .addValue("metadata", request.metadata?.let(objectMapper::writeValueAsString))

        return jdbc.queryForObject(sql, params, ::mapRowToPayout)!!
    }

    private fun findByIdempotencyKey(idempotencyKey: String, clientId: String): Payout? {
        val sql = """
            SELECT * FROM payouts
            WHERE client_id = :clientId AND idempotency_key = :idempotencyKey
            LIMIT 1
        """.trimIndent()
        val params = MapSqlParameterSource()
            .addValue("clientId", clientId)
            .addValue("idempotencyKey", idempotencyKey)
        return jdbc.query(sql, params, ::mapRowToPayout).firstOrNull()
    }

    private fun isUniqueViolation(ex: DataIntegrityViolationException): Boolean {
        // Unwrap to the JDBC SQLException to inspect the SQLState code
        var cause: Throwable? = ex
        while (cause != null) {
            if (cause is java.sql.SQLException && cause.sqlState == PG_UNIQUE_VIOLATION_ERR_CODE) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapRowToPayout(rs: ResultSet, @Suppress("UNUSED_PARAMETER") rowNum: Int) = Payout(
        id           = UUID.fromString(rs.getString("id")),
        idempotencyKey = rs.getString("idempotency_key"),
        clientId     = rs.getString("client_id"),
        recipientId  = rs.getString("recipient_id"),
        amount       = rs.getBigDecimal("amount"),
        currency     = rs.getString("currency"),
        status       = PayoutStatus.valueOf(rs.getString("status")),
        reference    = rs.getString("reference"),
        metadata     = rs.getString("metadata")?.let {
            objectMapper.readValue(it, Map::class.java) as Map<String, Any>
        },
        createdAt    = rs.getTimestamp("created_at").toInstant(),
        updatedAt    = rs.getTimestamp("updated_at").toInstant(),
    )
}
