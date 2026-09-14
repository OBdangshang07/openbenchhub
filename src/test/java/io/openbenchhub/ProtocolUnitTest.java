package io.openbenchhub;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.openbenchhub.auth.RequestLimits;
import io.openbenchhub.common.*;
import io.openbenchhub.storage.LocalStorage;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ProtocolUnitTest {
    @Test void usesRfc8785RatherThanMapInsertionOrder() {
        var json = new Json(new ObjectMapper());
        assertThat(json.canonical(Map.of("z", 1.0, "a", "中文"))).isEqualTo("{\"a\":\"中文\",\"z\":1}");
        assertThat(Json.hash(json.canonical(Map.of("z", 1.0, "a", "中文"))))
            .isEqualTo(Json.hash(json.canonical(Map.of("a", "中文", "z", 1))));
    }
    @Test void rateLimiterRejectsAfterAllowance() {
        var limiter = new RequestLimits(); limiter.check("fixture", 2); limiter.check("fixture", 2);
        assertThatThrownBy(() -> limiter.check("fixture", 2)).isInstanceOf(ApiException.class)
            .satisfies(ex -> assertThat(((ApiException)ex).status.value()).isEqualTo(429));
    }
    @Test void encodedAndPlatformSpecificTraversalIsRejected() {
        for (String path : new String[]{"../x", "/x", "x//y", "x/./y", "x/../y", "C:/x", "x\\y", "%2e%2e/x"})
            assertThatThrownBy(() -> LocalStorage.validatePath(path)).isInstanceOf(ApiException.class);
        LocalStorage.validatePath("assets/app.min.js");
    }
}
