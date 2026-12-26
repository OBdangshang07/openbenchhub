package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.common.*;
import io.openbenchhub.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class StorageAbuseIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Db db;
    @Autowired S3Mirror s3;
    @TempDir Path temp;
    private record User(String id,String token) {}
    private User user()throws Exception {
        var response=mvc.perform(post("/api/v1/auth/register").with(r->{r.setRemoteAddr(UUID.randomUUID().toString());return r;})
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("login","abusefix_"+UUID.randomUUID().toString().substring(0,12),"password","isolated-test-password"))))
            .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(201);var body=json.readTree(response.getContentAsString());
        return new User(body.at("/user/id").asText(),body.path("accessToken").asText());
    }
    private byte[] zip(int mebibytes,boolean random)throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("index.html"));out.write("<!doctype html><title>Isolated security fixture</title>".getBytes(StandardCharsets.UTF_8));out.closeEntry();
            out.putNextEntry(new ZipEntry("payload.txt"));byte[] block=new byte[65536];Arrays.fill(block,(byte)' ');var rng=new Random(10424);
            for(int i=0;i<mebibytes*16;i++){if(random)rng.nextBytes(block);out.write(block);}out.closeEntry();
        }
        return bytes.toByteArray();
    }
    private MockHttpServletResponse upload(User user,byte[] bytes,String key)throws Exception {
        return mvc.perform(multipart("/api/v1/assets").file(new MockMultipartFile("file","fixture.zip","application/zip",bytes))
            .param("purpose","SUBMISSION").header("Authorization","Bearer "+user.token()).header("Idempotency-Key",key))
            .andReturn().getResponse();
    }
    @Test void rejectsLargeHighlyCompressedArchiveAndRollsBackReceipt()throws Exception {
        User user=user();String key=UUID.randomUUID().toString();
        var bad=upload(user,zip(49,false),key);
        assertThat(bad.getStatus()).isEqualTo(400);assertThat(bad.getContentAsString(StandardCharsets.UTF_8)).contains("展开比例异常");
        assertThat(db.jdbc.queryForObject("select count(*) from assets where owner_id=?",Long.class,user.id())).isZero();
        // A rejected upload must not consume the idempotency key or leave an asset record.
        assertThat(upload(user,zip(0,false),key).getStatus()).isEqualTo(201);
    }
    @Test void acceptsHighlyCompressibleSmallArchive()throws Exception {
        User user=user();var response=upload(user,zip(9,false),UUID.randomUUID().toString());
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        var body=json.readTree(response.getContentAsString());
        assertThat(db.jdbc.queryForObject("select storage_bytes from assets where id=?",Long.class,body.path("id").asText())).isGreaterThan(9L*1024*1024);
    }
    @Test void acceptsOrdinaryLargeArchiveWithUnchangedDigest()throws Exception {
        User user=user();byte[] bytes=zip(12,true);var response=upload(user,bytes,UUID.randomUUID().toString());
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        assertThat(json.readTree(response.getContentAsString()).path("sha256").asText()).isEqualTo(Json.hash(bytes));
    }
    private byte[] corruptCentralDirectory(byte[] bytes,int field) {
        byte[] result=bytes.clone();
        for(int i=0;i<result.length-46;i++)if(result[i]==0x50&&result[i+1]==0x4b&&result[i+2]==0x01&&result[i+3]==0x02){result[i+field]^=0x01;return result;}
        throw new AssertionError("Central directory missing from fixture");
    }
    @Test void rejectsForgedZipSizeWithoutKeepingAsset()throws Exception {
        User user=user();var response=upload(user,corruptCentralDirectory(zip(0,false),24),UUID.randomUUID().toString());
        assertThat(response.getStatus()).isEqualTo(400);assertThat(response.getContentAsString()).contains("Invalid ZIP archive");
        assertThat(db.jdbc.queryForObject("select count(*) from assets where owner_id=?",Long.class,user.id())).isZero();
    }
    @Test void rejectsForgedZipCrcWithoutKeepingAsset()throws Exception {
        User user=user();var response=upload(user,corruptCentralDirectory(zip(0,false),16),UUID.randomUUID().toString());
        assertThat(response.getStatus()).isEqualTo(400);assertThat(response.getContentAsString()).contains("Invalid ZIP archive");
        assertThat(db.jdbc.queryForObject("select count(*) from assets where owner_id=?",Long.class,user.id())).isZero();
    }
    @Test void pendingImageCapacityAlsoProtectsOrdinaryUploads()throws Exception {
        User user=user();User reserving=user();String id=UUID.randomUUID().toString();
        db.jdbc.update("insert into image_uploads(id,owner_id,purpose,idempotency_key,request_hash,files_json,total_bytes,reserved_bytes,status,created_at,updated_at,expires_at) values(?,?,'SUBMISSION',?,?,'[]',0,?,'UPLOADING',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6),INTERVAL 1 HOUR))",id,reserving.id(),UUID.randomUUID().toString(),"0".repeat(64),Long.MAX_VALUE/8);
        try {
            var response=upload(user,zip(0,false),UUID.randomUUID().toString());
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(json.readTree(response.getContentAsString()).path("code").asText()).isEqualTo("STORAGE_CAPACITY_LOW");
            assertThat(db.jdbc.queryForObject("select count(*) from assets where owner_id=?",Long.class,user.id())).isZero();
        } finally { db.jdbc.update("delete from image_uploads where id=?",id); }
    }
    @Test void insufficientDiskRefusesBeforeCreatingAnAssetDirectory()throws Exception {
        var storage=new LocalStorage(temp.toString(),s3,Long.MAX_VALUE);
        assertThatThrownBy(()->storage.store(UUID.randomUUID().toString(),"test.html",new ByteArrayInputStream(new byte[]{1}),1))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code).isEqualTo("STORAGE_CAPACITY_LOW"));
        try(var paths=Files.list(temp)){assertThat(paths.count()).isZero();}
    }
}
