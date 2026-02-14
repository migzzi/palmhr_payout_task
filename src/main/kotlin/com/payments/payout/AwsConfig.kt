package com.payments.payout

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sqs.SqsClient
import java.net.URI

@Configuration
class AwsConfig(
    @Value("\${aws.region:us-east-1}") private val region: String,
    @Value("\${aws.sqs.endpoint-override:}") private val endpointOverride: String,
) {


    @Bean
    fun sqsClient(): SqsClient {
        val builder = SqsClient.builder()
            .region(Region.of(region))
            .credentialsProvider(DefaultCredentialsProvider.create())

        if (endpointOverride.isNotBlank()) {
            builder.endpointOverride(URI.create(endpointOverride))
        }

        return builder.build()
    }

    @Bean
    fun objectMapper(): ObjectMapper =
        ObjectMapper().registerKotlinModule()
}
