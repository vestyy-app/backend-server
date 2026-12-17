package com.vestyy.backend.service.asset;

import com.vestio.common.error.InternalException;
import com.vestyy.backend.config.infrastructure.AwsProperties;
import com.vestyy.backend.http.common.ApiErrorCode;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class SqsEventPublisher {

    private final SqsClient sqsClient;
    private final AwsProperties awsProperties;
    private final ObjectMapper objectMapper;

    /**
     * Serializes and sends a listing-assets event to the configured image-processing queue.
     *
     * @param userId listing owner ID
     * @param listingId listing receiving the assets
     * @param objectKeys full S3 keys of uploaded originals
     * @throws InternalException if the event cannot be serialized
     */
    public void publishListingAssetsAdded(UUID userId, UUID listingId, List<String> objectKeys) {
        try {
            publish(
                    awsProperties.sqs().queues().imageProcessing(),
                    objectMapper.writeValueAsString(new ListingAssetsAddedEvent(userId, listingId, objectKeys)));
        } catch (JacksonException exception) {
            throw new InternalException(
                    ApiErrorCode.ERR_INTERNAL_SERVER_ERROR, "Could not serialize listing-assets event", exception);
        }
    }

    private void publish(String queueUrl, String messageBody) {
        sqsClient.sendMessage(SendMessageRequest.builder()
                .queueUrl(queueUrl)
                .messageBody(messageBody)
                .build());
    }

    private record ListingAssetsAddedEvent(UUID userId, UUID listingId, List<String> assetKeys) {}
}
