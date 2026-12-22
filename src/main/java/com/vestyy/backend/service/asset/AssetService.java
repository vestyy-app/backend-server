package com.vestyy.backend.service.asset;

import com.vestyy.backend.config.asset.ImageUploadProperties;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;

@Service
@RequiredArgsConstructor
public class AssetService {

    private final ImageUploadProperties imageUploadProperties;
    private final S3AssetsService s3AssetsService;
    private final SqsEventPublisher sqsEventPublisher;

    /**
     * Validates and stores a profile image with a new asset ID. Checks size, extension and JPEG,
     * PNG or WebP signatures against the declared content type.
     *
     * @param userId profile owner ID
     * @param image non-empty image upload
     * @return profile image key relative to the configured users prefix
     * @throws ResponseStatusException if validation fails or S3 storage is unavailable
     * @throws IllegalArgumentException if the uploaded bytes cannot be read
     */
    public String uploadUserProfileImage(UUID userId, MultipartFile image) {
        return uploadIdentityImage(userId, null, null, image);
    }

    public void deleteListingAssets(UUID listingId) {
        s3AssetsService.deleteListingAssets(listingId);
    }

    public String uploadStoreImage(UUID ownerId, UUID storeId, String kind, MultipartFile image) {
        return uploadIdentityImage(ownerId, storeId, kind, image);
    }

    public void deleteStoreImage(UUID ownerId, UUID storeId, String key) {
        s3AssetsService.deleteStoreImage(ownerId, storeId, key);
    }

    private String uploadIdentityImage(UUID userId, UUID storeId, String kind, MultipartFile image) {
        if (image.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A non-empty image is required");
        }
        validateImage(image);
        try {
            byte[] content = imageSignature(image);
            String extension;
            String contentType;
            if (content.length >= 8
                    && content[0] == (byte) 0x89
                    && content[1] == 'P'
                    && content[2] == 'N'
                    && content[3] == 'G'
                    && content[4] == 13
                    && content[5] == 10
                    && content[6] == 26
                    && content[7] == 10) {
                extension = "png";
                contentType = "image/png";
            } else if (content.length >= 3
                    && content[0] == (byte) 0xff
                    && content[1] == (byte) 0xd8
                    && content[2] == (byte) 0xff) {
                extension = "jpg";
                contentType = "image/jpeg";
            } else if (content.length >= 12
                    && content[0] == 'R'
                    && content[1] == 'I'
                    && content[2] == 'F'
                    && content[3] == 'F'
                    && content[8] == 'W'
                    && content[9] == 'E'
                    && content[10] == 'B'
                    && content[11] == 'P') {
                extension = "webp";
                contentType = "image/webp";
            } else {
                throw new ResponseStatusException(
                        HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Use a JPEG, PNG or WebP profile image");
            }
            if (!contentType.equals(image.getContentType())) {
                throw new ResponseStatusException(
                        HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Image content does not match its content type");
            }
            return storeId == null
                    ? s3AssetsService.putUserProfileImage(userId, UUID.randomUUID(), image, extension, contentType)
                    : s3AssetsService.putStoreImage(
                            userId, storeId, kind, UUID.randomUUID(), image, extension, contentType);
        } catch (IOException exception) {
            throw new IllegalArgumentException("Could not read uploaded image", exception);
        } catch (SdkException exception) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Could not store profile image", exception);
        }
    }

    /**
     * Deletes a stored profile image after checking its key belongs to the supplied user.
     *
     * @param userId profile owner ID
     * @param key image key relative to the users prefix
     * @throws IllegalArgumentException if the key is outside the user's profile prefix
     */
    public void deleteUserProfileImage(UUID userId, String key) {
        s3AssetsService.deleteUserProfileImage(userId, key);
    }

    /**
     * Uploads non-empty listing images after validating all of them against size and extension
     * limits. Ignores empty files; does not queue optimization or change listing references.
     *
     * @param listingId listing receiving the images
     * @param images uploaded files in display order
     * @return new asset IDs and S3 object keys, preserving the non-empty files' order
     * @throws ResponseStatusException if no non-empty files remain or image validation fails
     * @throws IllegalArgumentException if uploaded bytes cannot be read
     */
    public List<UploadedAsset> uploadListingImages(UUID listingId, List<MultipartFile> images) {
        List<MultipartFile> files =
                images.stream().filter(image -> !image.isEmpty()).toList();
        if (files.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one non-empty image is required");
        }
        files.forEach(this::validateImage);

        return files.stream().map(image -> uploadListingImage(listingId, image)).toList();
    }

    /**
     * Publishes uploaded object keys to the image-processing queue.
     *
     * @param userId listing owner ID
     * @param listingId listing receiving the assets
     * @param assets uploaded assets to process
     */
    public void queueListingImageOptimization(UUID userId, UUID listingId, List<UploadedAsset> assets) {
        List<String> objectKeys = assets.stream().map(UploadedAsset::objectKey).toList();
        sqsEventPublisher.publishListingAssetsAdded(userId, listingId, objectKeys);
    }

    private void validateImage(MultipartFile image) {
        long maxBytes = imageUploadProperties.maxFileSize().toBytes();
        if (image.getSize() > maxBytes) {
            throw new ResponseStatusException(
                    HttpStatus.CONTENT_TOO_LARGE, "Images must be at most " + maxBytes + " bytes");
        }
        String contentType = image.getContentType();
        String filename = imageFilename(image);
        int dotIndex = filename.lastIndexOf('.');
        String extension = dotIndex > 0 ? filename.substring(dotIndex + 1).toLowerCase(Locale.ROOT) : "";
        if (contentType == null
                || !contentType.startsWith("image/")
                || !imageUploadProperties.allowedExtensions().contains(extension)) {
            throw new ResponseStatusException(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Allowed image extensions: "
                            + String.join(
                                    ", ",
                                    imageUploadProperties.allowedExtensions().stream()
                                            .sorted()
                                            .toList()));
        }
    }

    private String imageFilename(MultipartFile image) {
        String originalFilename = image.getOriginalFilename();
        String normalizedFilename = originalFilename == null ? "" : originalFilename.replace('\\', '/');
        return normalizedFilename.substring(normalizedFilename.lastIndexOf('/') + 1);
    }

    private UploadedAsset uploadListingImage(UUID listingId, MultipartFile image) {
        UUID assetId = UUID.randomUUID();
        String objectKey = s3AssetsService.putListingAsset(
                listingId, assetId, imageFilename(image), image, image.getContentType());
        return new UploadedAsset(assetId, objectKey);
    }

    private byte[] imageSignature(MultipartFile image) throws IOException {
        try (InputStream stream = image.getInputStream()) {
            return stream.readNBytes(12);
        }
    }

    public record UploadedAsset(UUID id, String objectKey) {}
}
