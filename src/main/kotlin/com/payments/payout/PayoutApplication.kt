package com.payments.payout

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class PayoutApplication

fun main(args: Array<String>) {
    runApplication<PayoutApplication>(*args)
}
