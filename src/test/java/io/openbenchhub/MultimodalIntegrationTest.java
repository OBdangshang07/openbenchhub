package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.auth.*;
import io.openbenchhub.storage.*;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class MultimodalIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper mapper;@Autowired Users users;@Autowired ImageUploadService uploads;@Autowired ImageSets images;@Autowired Db db;
    record User(String token,String id) {}
    private JsonNode call(MockHttpServletRequestBuilder req,User user,Object data,int expected)throws Exception {
        if(user!=null)req.header("Authorization","Bearer "+user.token);req.with(r->{r.setRemoteAddr("image-test-"+UUID.randomUUID());return r;});
        if(data!=null)req.contentType("application/json").content(mapper.writeValueAsBytes(data));var res=mvc.perform(req).andReturn().getResponse();assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);return res.getContentAsByteArray().length==0?mapper.createObjectNode():mapper.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }
    private User user(boolean admin)throws Exception {var r=call(post("/api/v1/auth/register"),null,Map.of("login","image_"+UUID.randomUUID().toString().substring(0,8),"password","123456"),201);String id=r.at("/user/id").asText();if(admin){var u=users.findById(id).orElseThrow();u.role="ADMIN";users.saveAndFlush(u);}return new User(r.path("accessToken").asText(),id);}
    private byte[] png(int color)throws IOException {var image=new BufferedImage(40,30,BufferedImage.TYPE_INT_RGB);for(int x=0;x<40;x++)for(int y=0;y<30;y++)image.setRGB(x,y,color);var out=new ByteArrayOutputStream();ImageIO.write(image,"png",out);return out.toByteArray();}
    private String imageSet(User u,String purpose)throws Exception {return imageSet(u,purpose,0);}
    private String imageSet(User u,String purpose,int offset)throws Exception {byte[] a=png(0xff2200+offset),b=png(0x0077ff+offset);var session=call(post("/api/v1/image-uploads").header("Idempotency-Key","images-"+UUID.randomUUID()),u,Map.of("purpose",purpose,"files",List.of(Map.of("filename","GPT-model/a.png","sizeBytes",a.length,"sha256",Json.hash(a)),Map.of("filename","GPT-model/b.png","sizeBytes",b.length,"sha256",Json.hash(b)))),201);String id=session.path("id").asText();
        call(put("/api/v1/image-uploads/"+id+"/files/0/parts/0").contentType("application/octet-stream").content(a),u,null,200);
        call(put("/api/v1/image-uploads/"+id+"/files/1/parts/0").contentType("application/octet-stream").content(b),u,null,200);
        call(post("/api/v1/image-uploads/"+id+"/complete"),u,null,200);for(int n=0;n<40;n++){uploads.processQueue();var r=call(get("/api/v1/image-uploads/"+id),u,null,200);if(r.path("status").asText().equals("READY"))return r.at("/asset/id").asText();if(r.path("status").asText().equals("FAILED"))throw new AssertionError(r.toString());Thread.sleep(250);}throw new AssertionError("Worker did not finish");}
    private JsonNode benchmark(User owner,List<String> resources,String task,String mode,String group)throws Exception {return call(post("/api/v1/benchmarks"),owner,Map.of("spec",Map.of("title","Synthetic multimodal fixture","category","MULTIMODAL","prompt","Describe the colors in the fixture images.","resourceIds",resources,"vision",Map.of("task",task,"datasetMode",group),"evaluation",Map.of("mode",mode))),201);}
    private JsonNode publish(User u,User admin,JsonNode v)throws Exception {String id=v.path("id").asText();call(post("/api/v1/versions/"+id+"/request-review"),u,null,200);return call(post("/api/v1/admin/versions/"+id+"/review"),admin,Map.of("approve",true),200);}
    private JsonNode submission(User u,JsonNode v,String asset,String text)throws Exception {var data=new HashMap<String,Object>();data.put("manifestHash",v.path("manifestHash").asText());data.put("run",Map.of("model","Synthetic Image Model "+u.id));if(asset!=null)data.put("assetId",asset);if(text!=null)data.put("textContent",text);var created=call(post("/api/v1/versions/"+v.path("id").asText()+"/submissions").header("Idempotency-Key","vision-"+UUID.randomUUID()),u,data,201);return call(post("/api/v1/submissions/"+created.path("id").asText()+"/seal"),u,null,200);}

    @Test void chunksAreOwnedResumableIdempotentAndQuotaIsReleasedOnCancel()throws Exception {
        var owner=user(false);var other=user(false);String key="resume-"+UUID.randomUUID();byte[] content=png(0x55ff44);var input=Map.of("purpose","RESOURCE","files",List.of(Map.of("filename","中文图片.png","sizeBytes",content.length)));
        var first=call(post("/api/v1/image-uploads").header("Idempotency-Key",key),owner,input,201);String id=first.path("id").asText();assertThat(call(post("/api/v1/image-uploads").header("Idempotency-Key",key),owner,input,201).path("id")).isEqualTo(first.path("id"));
        call(get("/api/v1/image-uploads/"+id),other,null,404);call(post("/api/v1/image-uploads/"+id+"/complete"),owner,null,409);
        String path="/api/v1/image-uploads/"+id+"/files/0/parts/0";call(put(path).contentType("application/octet-stream").content(new byte[]{1}),owner,null,400);
        call(put(path).contentType("application/octet-stream").content(content),owner,null,200);call(put(path).contentType("application/octet-stream").content(content),owner,null,200);content[content.length-1]^=1;call(put(path).contentType("application/octet-stream").content(content),owner,null,409);
        assertThat(call(get("/api/v1/image-uploads/"+id),owner,null,200).path("parts")).hasSize(1);call(delete("/api/v1/image-uploads/"+id),owner,null,204);
        assertThat(db.jdbc.queryForObject("select count(*) from image_uploads where id=? and status='CANCELED'",Integer.class,id)).isEqualTo(1);
    }
    @Test void originalsRemainPrivateUntilPublishedAndBlindImagesDoNotRevealIdsOrFilenames()throws Exception {
        var owner=user(false);var outsider=user(false);var admin=user(true);String asset=imageSet(owner,"SUBMISSION");call(get("/api/v1/assets/"+asset+"/images"),null,null,404);
        assertThat(images.manifest(asset).items()).hasSize(2);assertThat(images.manifest(asset).items().getFirst().sha256()).isEqualTo(Json.hash(png(0xff2200)));
        var v=publish(owner,admin,benchmark(owner,List.of(),"IMAGE_GENERATION","HUMAN_PAIRWISE","GROUP"));var s=submission(owner,v,asset,null);String asset2=imageSet(outsider,"SUBMISSION",2);submission(outsider,v,asset2,null);
        call(get("/api/v1/assets/"+asset+"/images"),null,null,200);var status=call(get("/api/v1/versions/"+v.path("id").asText()+"/comparison-status"),admin,null,200);assertThat(status.path("canParticipate").asBoolean()).isTrue();
        var pair=call(post("/api/v1/versions/"+v.path("id").asText()+"/pairs"),admin,null,200);assertThat(pair.at("/left/images")).hasSize(2);assertThat(pair.toString()).doesNotContain(asset,asset2,"GPT-model",s.path("id").asText());
        String preview="/internal/preview/pairs/"+pair.path("id").asText()+"/left/images/image-0001.webp";var response=mvc.perform(get(preview).header("X-Preview-Key","integration-test-only-preview-secret-32-characters")).andReturn().getResponse();assertThat(response.getStatus()).isEqualTo(200);assertThat(response.getContentType()).isEqualTo("image/webp");assertThat(new String(response.getContentAsByteArray(),StandardCharsets.ISO_8859_1)).doesNotContain("GPT-model");
    }
    @Test void privateImageAnswersAreFrozenAndPartialAnswersAreNotCompleteScores()throws Exception {
        var owner=user(false);var admin=user(true);var runner=user(false);String asset=imageSet(owner,"RESOURCE");var draft=benchmark(owner,List.of(asset),"IMAGE_UNDERSTANDING","IMAGE_ANSWERS","PER_IMAGE");String id=draft.path("id").asText();call(post("/api/v1/versions/"+id+"/request-review"),owner,null,400);
        var key=Map.of("answers",Map.of("case-0001",List.of("red"),"case-0002",List.of("blue")),"caseSensitive",false);call(put("/api/v1/versions/"+id+"/image-key"),owner,key,204);call(get("/api/v1/versions/"+id+"/image-key"),runner,null,403);call(get("/api/v1/versions/"+id+"/image-key"),null,null,401);
        var v=publish(owner,admin,draft);call(put("/api/v1/versions/"+id+"/image-key"),owner,key,409);var publicConfig=call(get("/api/v1/versions/"+id+"/images"),null,null,200);assertThat(publicConfig.path("cases")).hasSize(2);assertThat(publicConfig.toString()).doesNotContain("\"red\"","\"blue\"","nonce");
        var partial=submission(runner,v,null,"{\"case-0001\":\"RED\"}");var evaluated=call(get("/api/v1/submissions/"+partial.path("id").asText()+"/evaluations"),null,null,200).get(0);assertThat(evaluated.path("status").asText()).isEqualTo("PARTIAL");assertThat(evaluated.at("/details/coverage").asDouble()).isEqualTo(0.5);
        var complete=submission(runner,v,null,"{\"case-0001\":\"red\",\"case-0002\":\"wrong\"}");assertThat(call(get("/api/v1/submissions/"+complete.path("id").asText()+"/evaluations"),null,null,200).get(0).path("score").asDouble()).isEqualTo(50);
    }
    @Test void imageSetsRejectTraversalAndInvalidTypesBeforeAcceptingBytes()throws Exception {var owner=user(false);call(post("/api/v1/image-uploads").header("Idempotency-Key","unsafe-"+UUID.randomUUID()),owner,Map.of("purpose","RESOURCE","files",List.of(Map.of("filename","../evil.png","sizeBytes",10))),400);call(post("/api/v1/image-uploads").header("Idempotency-Key","unsafe-"+UUID.randomUUID()),owner,Map.of("purpose","SUBMISSION","files",List.of(Map.of("filename","evil.svg","sizeBytes",10))),400);}
}
