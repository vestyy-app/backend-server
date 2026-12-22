package com.vestyy.backend.service.asset;

import com.vestyy.backend.config.infrastructure.AwsProperties;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

@Service
@RequiredArgsConstructor
public class S3AssetsService {

    private final S3Client s3Client;
    private final AwsProperties awsProperties;

    /**
     * Stores a user asset under the configured users prefix.
     *
     * @param userId asset owner ID
     * @param assetId asset ID
     * @param fileName single-segment filename used to derive the extension
     * @param content object bytes
     * @param contentType S3 object content type
     * @return full S3 object key
     * @throws IllegalArgumentException if the filename is empty or contains path separators
     */
    public String putUserAsset(UUID userId, UUID assetId, String fileName, byte[] content, String contentType) {
        String key = assetKey(awsProperties.s3().usersPrefix(), userId, assetId, fileName);
        putObject(key, content, contentType);
        return key;
    }

    /**
     * Stores a profile image under the user's profile prefix.
     *
     * @param userId profile owner ID
     * @param assetId new image ID
     * @param content image bytes
     * @param extension image extension without the dot
     * @param contentType image media type
     * @return image key relative to the configured users prefix
     */
    public String putStoreImage(
            UUID ownerId,
            UUID storeId,
            String kind,
            UUID assetId,
            byte[] content,
            String extension,
            String contentType) {
        if (!"profile".equals(kind) && !"cover".equals(kind)) {
            throw new IllegalArgumentException("Unknown store image type");
        }
        String key = ownerId + "/stores/" + storeId + "/" + kind + "/" + assetId + "." + extension;
        putObject(awsProperties.s3().usersPrefix() + "/" + key, content, contentType);
        return key;
    }

    /** Streams a multipart store image; retries reopen the request's temporary upload. */
    public String putStoreImage(
            UUID ownerId,
            UUID storeId,
            String kind,
            UUID assetId,
            MultipartFile image,
            String extension,
            String contentType) {
        if (!"profile".equals(kind) && !"cover".equals(kind)) {
            throw new IllegalArgumentException("Unknown store image type");
        }
        String key = ownerId + "/stores/" + storeId + "/" + kind + "/" + assetId + "." + extension;
        putObject(awsProperties.s3().usersPrefix() + "/" + key, image, contentType);
        return key;
    }

    public String putUserProfileImage(
            UUID userId, UUID assetId, MultipartFile image, String extension, String contentType) {
        String key = userId + "/profile/" + assetId + "." + extension;
        putObject(awsProperties.s3().usersPrefix() + "/" + key, image, contentType);
        return key;
    }

    public String putListingAsset(
            UUID listingId, UUID assetId, String fileName, MultipartFile image, String contentType) {
        String key = listingAssetKey(listingId, assetId, fileName);
        putObject(key, image, contentType);
        return key;
    }

    public void deleteStoreImage(UUID ownerId, UUID storeId, String key) {
        if (!key.startsWith(ownerId + "/stores/" + storeId + "/")) {
            throw new IllegalArgumentException("Image must belong to the store");
        }
        s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(awsProperties.s3().assetsBucket())
                .key(awsProperties.s3().usersPrefix() + "/" + key)
                .build());
    }

    public String putUserProfileImage(UUID userId, UUID assetId, byte[] content, String extension, String contentType) {
        String key = userId + "/profile/" + assetId + "." + extension;
        putObject(awsProperties.s3().usersPrefix() + "/" + key, content, contentType);
        return key;
    }

    /**
     * Deletes an image only when its relative key starts with the supplied user's profile prefix.
     *
     * @param userId profile owner ID
     * @param key image key relative to the configured users prefix
     * @throws IllegalArgumentException if the key does not belong to the user's profile prefix
     */
    public void deleteUserProfileImage(UUID userId, String key) {
        if (!key.startsWith(userId + "/profile/")) {
            throw new IllegalArgumentException("Profile image must belong to the current user");
        }
        s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(awsProperties.s3().assetsBucket())
                .key(awsProperties.s3().usersPrefix() + "/" + key)
                .build());
    }

    /**
     * Stores a listing original using the flat asset-ID filename layout.
     *
     * @param listingId listing ID
     * @param assetId asset ID
     * @param fileName single-segment filename used to derive the extension
     * @param content object bytes
     * @param contentType S3 object content type
     * @return full S3 object key
     * @throws IllegalArgumentException if the filename is empty or contains path separators
     */
    public String putListingAsset(UUID listingId, UUID assetId, String fileName, byte[] content, String contentType) {
        String key = listingAssetKey(listingId, assetId, fileName);
        putObject(key, content, contentType);
        return key;
    }

    /**
     * Reads an original user asset from S3.
     *
     * @param userId asset owner ID
     * @param assetId asset ID
     * @param fileName single-segment filename used to derive the extension
     * @return stored object bytes
     * @throws IllegalArgumentException if the filename is empty or contains path separators
     */
    public byte[] getUserAsset(UUID userId, UUID assetId, String fileName) {
        return getObject(assetKey(awsProperties.s3().usersPrefix(), userId, assetId, fileName));
    }

    /**
     * Reads a listing original from the flat layout, falling back to the legacy asset-ID/original
     * layout only when the first lookup returns HTTP 404.
     *
     * @param listingId listing ID
     * @param assetId asset ID
     * @param fileName single-segment filename used to derive the extension
     * @return stored object bytes
     * @throws IllegalArgumentException if the filename is empty or contains path separators
     * @throws S3Exception if either lookup fails without a usable fallback
     */
    public byte[] getListingAsset(UUID listingId, UUID assetId, String fileName) {
        try {
            return getObject(listingAssetKey(listingId, assetId, fileName));
        } catch (S3Exception exception) {
            if (exception.statusCode() != 404) {
                throw exception;
            }
            return getObject(assetKey(awsProperties.s3().listingsPrefix(), listingId, assetId, fileName));
        }
    }

    /**
     * Lists all S3 objects under the user's asset prefix, following S3 pagination.
     *
     * @param userId user ID
     * @return all matching S3 object metadata
     */
    public List<S3Object> listUserAssets(UUID userId) {
        return listObjects(prefix(awsProperties.s3().usersPrefix(), userId));
    }

    /**
     * Lists all S3 objects under the listing's asset prefix, following S3 pagination.
     *
     * @param listingId listing ID
     * @return all matching S3 object metadata
     */
    public List<S3Object> listListingAssets(UUID listingId) {
        return listObjects(prefix(awsProperties.s3().listingsPrefix(), listingId));
    }

    /** Removes originals and profile images beneath this user's UUID prefix. */
    public void deleteUserAssets(UUID userId) {
        deleteObjects(prefix(awsProperties.s3().usersPrefix(), userId));
    }

    /** Removes originals and optimized images beneath this listing's UUID prefix. */
    public void deleteListingAssets(UUID listingId) {
        deleteObjects(prefix(awsProperties.s3().listingsPrefix(), listingId));
    }

    private void deleteObjects(String prefix) {
        // Complete pagination before deleting so mutations cannot affect the listing cursor.
        for (S3Object object : listObjects(prefix)) {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(awsProperties.s3().assetsBucket())
                    .key(object.key())
                    .build());
        }
    }

    private void putObject(String key, byte[] content, String contentType) {
        s3Client.putObject(
                PutObjectRequest.builder()
                        .bucket(awsProperties.s3().assetsBucket())
                        .key(key)
                        .contentType(contentType)
                        .build(),
                RequestBody.fromBytes(content));
    }

    private void putObject(String key, MultipartFile image, String contentType) {
        try (MultipartContent content = new MultipartContent(image)) {
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(awsProperties.s3().assetsBucket())
                            .key(key)
                            .contentType(contentType)
                            .build(),
                    RequestBody.fromContentProvider(content, image.getSize(), contentType));
        } catch (IOException exception) {
            throw new IllegalArgumentException("Could not read uploaded image", exception);
        }
    }

    /** Owns each attempt's stream and closes it on retry, success and failure. */
    private static final class MultipartContent implements ContentStreamProvider, AutoCloseable {
        private final MultipartFile image;
        private InputStream current;
        private boolean closed;

        private MultipartContent(MultipartFile image) {
            this.image = image;
        }

        @Override
        public InputStream newStream() {
            if (closed) throw new IllegalStateException("Upload has completed");
            try {
                closeCurrent();
                current = image.getInputStream();
                return current;
            } catch (IOException exception) {
                throw new IllegalArgumentException("Could not read uploaded image", exception);
            }
        }

        private void closeCurrent() throws IOException {
            if (current != null) {
                InputStream previous = current;
                current = null;
                previous.close();
            }
        }

        @Override
        public void close() throws IOException {
            closed = true;
            closeCurrent();
        }
    }

    private byte[] getObject(String key) {
        return s3Client.getObjectAsBytes(GetObjectRequest.builder()
                        .bucket(awsProperties.s3().assetsBucket())
                        .key(key)
                        .build())
                .asByteArray();
    }

    private List<S3Object> listObjects(String prefix) {
        return s3Client
                .listObjectsV2Paginator(request ->
                        request.bucket(awsProperties.s3().assetsBucket()).prefix(prefix))
                .contents()
                .stream()
                .toList();
    }

    private String assetKey(String assetPrefix, UUID ownerId, UUID assetId, String fileName) {
        return prefix(assetPrefix, ownerId) + assetId + "/original" + extension(fileName);
    }

    private String listingAssetKey(UUID listingId, UUID assetId, String fileName) {
        return prefix(awsProperties.s3().listingsPrefix(), listingId) + assetId + extension(fileName);
    }

    private String prefix(String assetPrefix, UUID ownerId) {
        return "%s/%s/".formatted(assetPrefix, ownerId);
    }

    private String extension(String fileName) {
        if (fileName == null || fileName.isBlank() || fileName.contains("/") || fileName.contains("\\")) {
            throw new IllegalArgumentException("Asset file name must be a single non-empty path segment");
        }
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dotIndex).toLowerCase(Locale.ROOT);
    }
}
