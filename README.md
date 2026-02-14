# Idempotent Payout Service

A production-ready implementation of idempotent payout creation built with **Kotlin + Spring Boot**, backed by **PostgreSQL**, and deployed via **AWS SQS + Terraform**.

---

## Repository Structure

```
app/                                          # Root — Spring Boot Kotlin application
├── README.md
├── build.gradle.kts
├── settings.gradle.kts
├── Dockerfile
├── docker-compose.yml
├── src/
│   ├── main/
│   │   ├── kotlin/com/payments/payout/
│   │   │   ├── PayoutApplication.kt          # Spring Boot entry point
│   │   │   ├── PayoutController.kt           # REST controller (POST /v1/payouts)
│   │   │   ├── PayoutService.kt              # Idempotent createPayout() logic
│   │   │   ├── PayoutEventPublisher.kt       # SQS event publisher
│   │   │   ├── PayoutModels.kt               # Domain types, request/response DTOs
│   │   │   ├── AwsConfig.kt                  # AWS SQS client bean
│   │   │   └── GlobalExceptionHandler.kt     # REST error handling
│   │   └── resources/
│   │       ├── application.yml               # Spring Boot config
│   │       └── db/migration/
│   │           └── V1__create_payouts_table.sql   # Flyway migration
│   └── test/kotlin/com/payments/payout/
│       ├── PayoutServiceTest.kt              # Unit tests — idempotency logic
│       └── PayoutControllerTest.kt           # MockMvc integration tests
├── infra/
│   └── terraform/
│       ├── main.tf                               # Provider + variable declarations
│       └── sqs.tf                                # SQS, DLQ, CloudWatch alarm, IAM
└── docs/
    └── Incident Report Idempotent Payout.docx    # Support + management communication
```

---

## How Idempotency Works

### Database layer

The `payouts` table enforces idempotency with a composite **UNIQUE constraint**:

```sql
CONSTRAINT uq_payouts_client_idempotency_key
    UNIQUE (client_id, idempotency_key)
```

This is the atomic single source of truth — no application-level locking is required.

### Application layer

The `PayoutService.createPayout()` follows an **INSERT-then-catch** pattern:

```
Client → POST /v1/payouts  (headers: X-Idempotency-Key, X-Client-Id)
            │
            ├─► INSERT INTO payouts … RETURNING *
            │        │
            │        ├─ Success ──────────────────► 201 Created  (responseType: CREATED)
            │        │                              + publish SQS event
            │        └─ SQLSTATE 23505
            │             (unique violation)
            │                 │
            │                 └─► SELECT existing row
            │                              │
            │                              └─► 200 OK  (responseType: EXISTING)
            │                                  (no SQS event re-published)
```

**Why INSERT-then-catch, not SELECT-then-INSERT?**

SELECT-then-INSERT has a TOCTOU (Time-Of-Check-Time-Of-Use) race: two concurrent threads can both read "no row" and both attempt to insert. The INSERT-then-catch pattern hands the race condition to PostgreSQL's atomic constraint engine — exactly one writer wins, all others receive `23505` and fall through to read the winning row.

### API Protocol

```
POST /v1/payouts
Headers:
  X-Idempotency-Key: <stable UUID per logical operation>
  X-Client-Id:       <tenant/system identifier>
  Content-Type:      application/json

Body:
{
  "recipientId": "recip-uuid",
  "amount":      "100.00",
  "currency":    "USD",
  "reference":   "optional-ref",
  "metadata":    { "key": "value" }
}

Responses:
  201 Created  → new payout, X-Idempotency-Result: CREATED
  200 OK       → existing payout, X-Idempotency-Result: EXISTING
  400          → missing header / invalid body
```

---

## AWS Infrastructure

| Resource | Purpose |
|---|---|
| `payouts-{env}.fifo` | FIFO SQS queue — ordered, deduplicated payout events per client |
| `payouts-dlq-{env}.fifo` | DLQ — captures messages that fail 3 processing attempts |
| `payouts-dlq-depth` | CloudWatch alarm — fires on first DLQ message (≥1 visible) |
| `payout-worker-policy` | Minimal IAM — ReceiveMessage/DeleteMessage on main queue only |

**Why FIFO?** Guarantees ordered processing per `messageGroupId` (clientId) and content-based deduplication via `messageDeduplicationId` (payoutId) — preventing downstream double-processing even if the publisher retries.

**Why DLQ alarm on threshold 1?** Duplicate payouts are a financial issue — the first failure must page on-call immediately.

---

## Running Locally

### Prerequisites
- Java 17+, Docker, Docker Compose

### Start all services

```bash
docker-compose up --build
```

This starts PostgreSQL, LocalStack (SQS), and the app on port 8080.

### Example request

```bash
curl -X POST http://localhost:8080/v1/payouts \
  -H "Content-Type: application/json" \
  -H "X-Idempotency-Key: $(uuidgen)" \
  -H "X-Client-Id: client-demo" \
  -d '{"recipientId":"recip-1","amount":"100.00","currency":"USD"}'
```

### Run tests

```bash
./gradlew test
```

### Terraform

```bash
cd infra/terraform
terraform init
terraform plan -var="alarm_sns_topic_arn=arn:aws:sns:us-east-1:123456789:alerts"
terraform apply
```

---

## Key Design Decisions

1. **DB constraint is the idempotency lock** — A `UNIQUE` index is atomic, survives horizontal scaling, and requires no distributed coordination.

2. **INSERT-then-catch over SELECT-then-INSERT** — Eliminates the TOCTOU race under concurrency.

3. **FIFO SQS queue** — Ordered delivery and deduplication prevents the downstream processor from creating duplicate side effects.

4. **DLQ + CloudWatch alarm at threshold 1** — Financial events cannot be silently dropped; the first failure pages on-call immediately.

5. **Least-privilege IAM** — Worker role is scoped to a single queue; it cannot write to the main queue or access other queues.

6. **Non-fatal SQS publish failure** — The payout DB record is committed before the SQS publish. A publish failure logs an error but does not roll back the transaction; events can be replayed from the DB.
