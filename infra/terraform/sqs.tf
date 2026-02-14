# =============================================================================
# SQS – Dead-Letter Queue (DLQ)
# Messages that fail processing maxReceiveCount times are moved here for
# inspection and replay rather than silently dropped.
# =============================================================================
resource "aws_sqs_queue" "payout_dlq" {
  name                       = "payouts-dlq-${var.environment}.fifo"
  fifo_queue                 = true
  content_based_deduplication = true

  # Retain failed messages for 14 days to allow investigation and replay
  message_retention_seconds  = 1209600 # 14 days

  tags = {
    Environment = var.environment
    Service     = "payments"
  }
}

# =============================================================================
# SQS – Payout Command Queue (FIFO)
# Consumed by the app: receives payout creation requests/commands.
# =============================================================================
resource "aws_sqs_queue" "payout_queue" {
  name                       = "payouts-${var.environment}.fifo"
  fifo_queue                 = true
  content_based_deduplication = true

  visibility_timeout_seconds = 60

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.payout_dlq.arn
    maxReceiveCount     = 3
  })

  tags = {
    Environment = var.environment
    Service     = "payments"
  }
}

# =============================================================================
# SQS – Payout Events Queue (FIFO)
# Domain events (PAYOUT_CREATED, etc...) are published here.
# Downstream consumers subscribe to this queue.
# =============================================================================
resource "aws_sqs_queue" "payout_events_queue" {
  name                       = "payouts-events-${var.environment}.fifo"
  fifo_queue                 = true
  content_based_deduplication = true

  message_retention_seconds = 345600 # 4 days

  tags = {
    Environment = var.environment
    Service     = "payments"
  }
}

# =============================================================================
# CloudWatch Alarm – DLQ depth
# Fires if any message lands in the DLQ, signalling a processing failure
# that requires immediate investigation.
# =============================================================================
resource "aws_cloudwatch_metric_alarm" "payout_dlq_depth" {
  alarm_name          = "payouts-dlq-depth-${var.environment}"
  alarm_description   = "Payout DLQ has messages — worker may be failing. Investigate immediately."

  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions = {
    QueueName = aws_sqs_queue.payout_dlq.name
  }

  # Trigger if DLQ has >= 1 message for 1 evaluation period of 60 seconds
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = 1
  period              = 60
  evaluation_periods  = 1
  statistic           = "Sum"
  treat_missing_data  = "notBreaching"

  alarm_actions = [var.alarm_sns_topic_arn]
  ok_actions    = [var.alarm_sns_topic_arn]

  tags = {
    Environment = var.environment
    Service     = "payments"
  }
}

# =============================================================================
# IAM – Minimal policy for the payout worker
# Principle of least privilege: the worker can only consume from the main
# queue and send to the DLQ.
# =============================================================================
data "aws_iam_policy_document" "payout_worker_policy_doc" {
  # Receive and process messages from the main queue
  statement {
    sid    = "ConsumePayoutQueue"
    effect = "Allow"
    actions = [
      "sqs:ReceiveMessage",
      "sqs:DeleteMessage",
      "sqs:GetQueueAttributes",
      "sqs:ChangeMessageVisibility",
    ]
    resources = [aws_sqs_queue.payout_queue.arn]
  }

  # Allow the worker to manually send failed messages to the DLq for replay
  statement {
    sid    = "SendToDLQ"
    effect = "Allow"
    actions = [
      "sqs:SendMessage",
      "sqs:GetQueueAttributes",
    ]
    resources = [aws_sqs_queue.payout_dlq.arn]
  }
}

resource "aws_iam_policy" "payout_worker_policy" {
  name        = "payout-worker-policy-${var.environment}"
  description = "Minimal SQS permissions for the payout worker"
  policy      = data.aws_iam_policy_document.payout_worker_policy_doc.json

  tags = {
    Environment = var.environment
    Service     = "payments"
  }
}

# =============================================================================
# IAM – Policy for the app (publisher of domain events)
# Publishes PAYOUT_CREATED etc. to events queue; fallback to DLQ on failure.
# =============================================================================
data "aws_iam_policy_document" "payout_publisher_policy_doc" {
  statement {
    sid    = "PublishToEventsQueue"
    effect = "Allow"
    actions = [
      "sqs:SendMessage",
      "sqs:GetQueueAttributes",
    ]
    resources = [aws_sqs_queue.payout_events_queue.arn]
  }

  statement {
    sid    = "PublishToDLQ"
    effect = "Allow"
    actions = [
      "sqs:SendMessage",
      "sqs:GetQueueAttributes",
    ]
    resources = [aws_sqs_queue.payout_dlq.arn]
  }
}

resource "aws_iam_policy" "payout_publisher_policy" {
  name        = "payout-publisher-policy-${var.environment}"
  description = "SQS publish permissions for domain events and DLQ fallback"
  policy      = data.aws_iam_policy_document.payout_publisher_policy_doc.json

  tags = {
    Environment = var.environment
    Service     = "payments"
  }
}

# =============================================================================
# Outputs
# =============================================================================
output "payout_queue_url" {
  description = "URL of the payout command queue (consumed by app, set as aws.sqs.payout-queue-url)"
  value       = aws_sqs_queue.payout_queue.url
}

output "payout_events_queue_url" {
  description = "URL of the payout domain events queue (set as aws.sqs.payout-events-queue-url)"
  value       = aws_sqs_queue.payout_events_queue.url
}

output "payout_dlq_url" {
  description = "URL of the payout Dead Letter Queue"
  value       = aws_sqs_queue.payout_dlq.url
}

output "payout_worker_policy_arn" {
  description = "ARN of the IAM policy to attach to the worker role"
  value       = aws_iam_policy.payout_worker_policy.arn
}


output "payout_publisher_policy_arn" {
  description = "ARN of the IAM policy to attach to the API (publisher) role"
  value       = aws_iam_policy.payout_publisher_policy.arn
}
