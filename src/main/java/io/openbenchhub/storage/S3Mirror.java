package io.openbenchhub.storage;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.*;

/** Private S3-compatible object backing; a capacity-checked local mirror is retained. */
@Component
public class S3Mirror implements AutoCloseable {
    private final S3Client client;private final String bucket;
    private final software.amazon.awssdk.services.s3.presigner.S3Presigner signer;
    public S3Mirror(@Value("${app.storage.s3.enabled:false}") boolean enabled,@Value("${app.storage.s3.endpoint:}") String endpoint,
        @Value("${app.storage.s3.bucket:openbenchhub}") String bucket,@Value("${app.storage.s3.region:us-east-1}") String region,
        @Value("${app.storage.s3.access-key:}") String access,@Value("${app.storage.s3.secret-key:}") String secret) {
        this.bucket=bucket;
        if(enabled){
            if(access.isBlank() || secret.isBlank() || endpoint.isBlank())throw new IllegalStateException("S3 storage requires endpoint and credentials");
            client=S3Client.builder().endpointOverride(URI.create(endpoint)).region(Region.of(region)).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(access,secret)))
                .overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(60)).apiCallAttemptTimeout(Duration.ofSeconds(20))).build();
            signer=software.amazon.awssdk.services.s3.presigner.S3Presigner.builder().endpointOverride(URI.create(endpoint)).region(Region.of(region))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(access,secret))).build();
        }else {client=null;signer=null;}
    }
    public boolean enabled(){return client!=null;}
    public void upload(String id,Path directory)throws IOException {
        if(!enabled())return;
        try(var files=Files.walk(directory)){
            for(var file:files.filter(Files::isRegularFile).toList()){
                String key=id+"/"+directory.relativize(file).toString().replace('\\','/');
                client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType("application/octet-stream").ifNoneMatch("*").build(),RequestBody.fromFile(file));
            }
        }
    }
    public boolean contains(String key){
        if(!enabled())return false;
        try{client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());return true;}catch(S3Exception e){if(e.statusCode()==404)return false;throw e;}
    }
    public void fetch(String key,Path target)throws IOException {
        if(!enabled())return;
        Files.createDirectories(target.getParent());Path temp=Files.createTempFile(target.getParent(),"s3-",".part");
        try(var in=client.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build());var out=Files.newOutputStream(temp)){
            byte[] buffer=new byte[8192];int count;long total=0;
            while((count=in.read(buffer))!=-1){total+=count;if(total>514L*1024*1024)throw new IOException("Stored object exceeds limits");out.write(buffer,0,count);}
        }catch(S3Exception ex){Files.deleteIfExists(temp);if(ex.statusCode()==404)throw new FileNotFoundException("Stored object not found");throw ex;}
        catch(Exception ex){Files.deleteIfExists(temp);throw ex;}
        try{Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temp);}
    }
    public void remove(String id){
        if(!enabled())return;
        for(var page:client.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).prefix(id+"/").build()))
            for(var object:page.contents())client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(object.key()).build());
    }
    public record SignedPart(String url,java.util.Map<String,String> headers,java.time.Instant expiresAt) {}
    public SignedPart signPart(String id,int file,int part,long size) {
        if(!enabled())throw new IllegalStateException("S3 is disabled");
        var put=PutObjectRequest.builder().bucket(bucket).key(id+"/chunks/"+file+"-"+part).contentType("application/octet-stream").contentLength(size).build();
        var signed=signer.presignPutObject(software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest.builder().signatureDuration(Duration.ofMinutes(10)).putObjectRequest(put).build());
        return new SignedPart(signed.url().toString(),java.util.Map.of("Content-Type","application/octet-stream"),java.time.Instant.now().plusSeconds(600));
    }
    public InputStream part(String id,int file,int part,long size) {
        if(!enabled())throw new IllegalStateException("S3 is disabled");
        String key=id+"/chunks/"+file+"-"+part;
        var head=client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());if(head.contentLength()!=size)throw io.openbenchhub.common.ApiException.bad("对象存储分片长度不正确");
        return client.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build());
    }
    public void removeParts(String id){if(!enabled())return;for(var page:client.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).prefix(id+"/chunks/").build()))for(var object:page.contents())client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(object.key()).build());}
    public void close(){if(client!=null)client.close();if(signer!=null)signer.close();}
}
