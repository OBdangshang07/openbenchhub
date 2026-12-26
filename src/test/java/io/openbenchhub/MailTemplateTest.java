package io.openbenchhub;
import io.openbenchhub.auth.MailTemplate;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class MailTemplateTest {
    @Test void onlyExpectedOwnOriginActionsBecomeButtons()throws Exception{
        String token="testOnlyToken123456789012345678901234567890";
        String binding=MailTemplate.render("OpenBenchHub 验证邮箱","请在1小时内验证邮箱。\nhttps://openbenchhub.com/account/email-confirm#token="+token,"https://openbenchhub.com");assertThat(binding).contains("验证邮箱","href=\"https://openbenchhub.com/account/email-confirm#token="+token);
        String external=MailTemplate.render("test","https://evil.invalid/reset-password#token="+token,"https://openbenchhub.com");assertThat(external).doesNotContain("href=\"https://evil.invalid");
        Path root=Path.of(".runtime/mail-enable-20261029");Files.createDirectories(root);Files.writeString(root.resolve("mail-binding-preview.html"),binding);
    }
    @Test void plainTextIsEscapedAndCodeCardContainsNoExternalAssets()throws Exception{
        Files.createDirectories(Path.of(".runtime/mail-enable-20261029"));
        String safe=MailTemplate.render("<script>test</script>","<img src=x onerror=alert(1)>","https://openbenchhub.com");assertThat(safe).doesNotContain("<script>","<img src=x").contains("&lt;script&gt;","&lt;img");
        String code=MailTemplate.render("OpenBenchHub 登录验证码","你的 OpenBenchHub 登录验证码是：123456\n5分钟内有效。","https://openbenchhub.com");assertThat(code).contains("123456","#F3EFE3","#221D13","#AE3A20").doesNotContain("<script","<img","@import");Files.writeString(Path.of(".runtime/mail-enable-20261029/mail-code-preview.html"),code);
    }
    @Test void resetAndPreviewUseTheSameBrandLayout()throws Exception{
        Files.createDirectories(Path.of(".runtime/mail-enable-20261029"));
        String root="https://openbenchhub.com";String reset=MailTemplate.render("OpenBenchHub 重置密码","请在1小时内打开以下链接：\n"+root+"/reset-password#token=testOnlyToken123456789012345678901234567890",root);assertThat(reset).contains("设置新密码","word-break:break-all");
        String preview=MailTemplate.render("OpenBenchHub 邮件样式预览","邮箱功能已接通。\n这封邮件用于确认暖纸底、墨色文字和朱砂红主题的显示效果，不含登录验证码或密码重置链接。\n无需回复。",root);Files.writeString(Path.of(".runtime/mail-enable-20261029/mail-style-preview.html"),preview);
    }
}
