package io.openbenchhub.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.erdtman.jcs.JsonCanonicalizer;
import org.springframework.stereotype.Component;

@Component
public class Json {
    private final ObjectMapper mapper;
    public Json(ObjectMapper mapper) { this.mapper = mapper; }
    public String write(Object value) {
        try { return mapper.writeValueAsString(value); } catch (Exception ex) { throw new IllegalStateException(ex); }
    }
    public <T> T read(String value, Class<T> type) {
        try { return mapper.readValue(value, type); } catch (Exception ex) { throw new IllegalStateException(ex); }
    }
    public JsonNode tree(String value) { return read(value, JsonNode.class); }
    public String canonical(Object value) {
        try { return new JsonCanonicalizer(write(value)).getEncodedString(); }
        catch (Exception ex) { throw ApiException.bad("Value cannot be represented by the canonical JSON protocol"); }
    }
    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }
    public static String hash(String text) { return hash(text.getBytes(StandardCharsets.UTF_8)); }
}
