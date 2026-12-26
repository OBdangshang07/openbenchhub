package io.openbenchhub;
import io.openbenchhub.storage.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.regions.Region;
class S3StorageIntegrationTest {
    @Test void signedImagePartsArePrivateBoundedAndCanBeCleaned()throws Exception {
        String endpoint=Objects.requireNonNull(System.getenv("TEST_S3_URL")),secret=Objects.requireNonNull(System.getenv("TEST_S3_SECRET")),bucket="images-"+UUID.randomUUID();
        try(var client=S3Client.builder().endpointOverride(java.net.URI.create(endpoint)).region(Region.US_EAST_1).forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("obh-test",secret))).build();var mirror=new S3Mirror(true,endpoint,bucket,"us-east-1","obh-test",secret)){
            client.createBucket(b->b.bucket(bucket));String id=UUID.randomUUID().toString();byte[] bytes="Synthetic image part".getBytes();var signed=mirror.signPart(id,0,0,bytes.length);
            var request=java.net.http.HttpRequest.newBuilder(java.net.URI.create(signed.url())).header("Content-Type","application/octet-stream").PUT(java.net.http.HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
            var response=java.net.http.HttpClient.newHttpClient().send(request,java.net.http.HttpResponse.BodyHandlers.ofString());assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            try(var in=mirror.part(id,0,0,bytes.length)){assertThat(in.readAllBytes()).isEqualTo(bytes);}
            assertThatThrownBy(()->mirror.part(id,0,0,bytes.length+1)).isInstanceOf(io.openbenchhub.common.ApiException.class);
            mirror.removeParts(id);assertThat(mirror.contains(id+"/chunks/0-0")).isFalse();client.deleteBucket(b->b.bucket(bucket));
        }
    }
    @Test void privateS3ObjectsRehydrateOnAnotherApiNodeAndRetainIntegrity()throws Exception{
        String endpoint=Objects.requireNonNull(System.getenv("TEST_S3_URL")),secret=Objects.requireNonNull(System.getenv("TEST_S3_SECRET")),bucket="test-"+UUID.randomUUID();
        try(var client=S3Client.builder().endpointOverride(java.net.URI.create(endpoint)).region(Region.US_EAST_1).forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("obh-test",secret))).build();var mirror=new S3Mirror(true,endpoint,bucket,"us-east-1","obh-test",secret)){
            client.createBucket(b->b.bucket(bucket));var first=new LocalStorage(Files.createTempDirectory(Path.of("target"),"s3-node-one").toString(),mirror);var second=new LocalStorage(Files.createTempDirectory(Path.of("target"),"s3-node-two").toString(),mirror);
            String id=UUID.randomUUID().toString();var bytes=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(bytes)){zip.putNextEntry(new ZipEntry("project/docs/index.html"));zip.write("<h1>S3 fixture</h1>".getBytes());zip.closeEntry();}
            var stored=first.store(id,"site.zip",new ByteArrayInputStream(bytes.toByteArray()),bytes.size());var asset=new Asset();asset.id=id;asset.sizeBytes=stored.sizeBytes();asset.sha256=stored.sha256();
            asset.staticSite=stored.staticSite();
            assertThat(second.previewInfo(asset).entrypoint()).isEqualTo("project/docs/index.html");
            assertThat(second.containsPreview(asset,"index.html")).isTrue();second.verify(asset);assertThat(Files.readString(second.preview(id,"project/docs/index.html"))).contains("S3 fixture");assertThat(Files.readAllBytes(second.blob(id))).isEqualTo(bytes.toByteArray());
            mirror.remove(id);assertThat(mirror.contains(id+"/blob")).isFalse();client.deleteBucket(b->b.bucket(bucket));
        }
    }
}
