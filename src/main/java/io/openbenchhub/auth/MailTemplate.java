package io.openbenchhub.auth;

import java.net.URI;
import java.util.regex.Pattern;

/** Table-based email layout using the site's paper, ink and seal colors; no external assets. */
public final class MailTemplate {
    private MailTemplate(){}
    private static String escape(String text){return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
    public static String render(String title,String body,String frontend){
        URI origin=URI.create(frontend);if(origin.getHost()==null||!java.util.Set.of("http","https").contains(origin.getScheme()))throw new IllegalArgumentException("Mail frontend URL must use HTTP(S)");
        String home=frontend.replaceAll("/+$",""),action=null,label=null;
        var urls=Pattern.compile("https?://[^\\s]+").matcher(body);
        while(urls.find())try{URI candidate=URI.create(urls.group());String path=candidate.getPath(),fragment=candidate.getRawFragment();
            if(origin.getScheme().equals(candidate.getScheme())&&origin.getRawAuthority().equals(candidate.getRawAuthority())&&candidate.getRawQuery()==null&&fragment!=null&&fragment.matches("token=[A-Za-z0-9_-]{20,100}")&&java.util.Set.of("/account/email-confirm","/reset-password").contains(path)){action=candidate.toASCIIString();label=path.equals("/reset-password")?"设置新密码":"验证邮箱";break;}
        }catch(IllegalArgumentException ignored){}
        String content="";var code=Pattern.compile("验证码是：([0-9]{6})").matcher(body);
        if(title.equals("OpenBenchHub 登录验证码")&&code.find()){
            content="<p style=\"margin:0 0 22px\">使用以下验证码登录你的 OpenBenchHub 账号：</p><table role=\"presentation\" width=\"100%\" style=\"border-collapse:collapse;background:#E9E3D4;border:1px solid #B9B09C\"><tr><td align=\"center\" style=\"padding:24px 12px\"><span style=\"font-family:Consolas,monospace;font-size:32px;font-weight:700;letter-spacing:7px;color:#AE3A20\">"+code.group(1)+"</span></td></tr></table><p style=\"margin:16px 0 0;color:#615A4B;font-size:13px\">5 分钟内有效 · 仅可使用一次<br>重新发送后旧码失效，请勿向他人提供验证码。</p>";
        }else{
            for(String line:body.split("\\R")){if(action!=null&&line.strip().equals(action))continue;if(!line.isBlank())content+="<p style=\"margin:0 0 14px;overflow-wrap:anywhere\">"+escape(line)+"</p>";}
            if(action!=null)content+="<table role=\"presentation\" style=\"margin:24px 0;border-collapse:collapse\"><tr><td bgcolor=\"#AE3A20\" style=\"border:1px solid #221D13\"><a href=\""+escape(action)+"\" style=\"display:inline-block;padding:13px 28px;color:#FFFFFF;text-decoration:none;font-size:15px;font-weight:700\">"+label+"</a></td></tr></table><p style=\"font-size:12px;color:#615A4B;margin:0 0 8px\">如果按钮无法打开，请复制以下链接到浏览器：</p><p style=\"font-size:11px;word-break:break-all;overflow-wrap:anywhere;margin:0\">"+escape(action)+"</p>";
        }
        return """
            <!doctype html><html lang="zh-CN"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light"><title>%s</title></head>
            <body style="margin:0;padding:0;background:#E9E3D4;color:#221D13;font-family:Arial,'Microsoft YaHei',sans-serif">
            <table role="presentation" width="100%%" style="border-collapse:collapse;background:#E9E3D4"><tr><td align="center" style="padding:28px 12px">
            <table role="presentation" width="600" style="width:100%%;max-width:600px;border-collapse:collapse;background:#F3EFE3;border:1px solid #B9B09C;table-layout:fixed">
            <tr><td style="padding:28px 28px 22px;border-top:5px solid #AE3A20;border-bottom:3px double #221D13"><a href="%s" style="font-family:Georgia,'Songti SC',serif;font-size:27px;font-weight:700;text-decoration:none;color:#221D13">OpenBenchHub</a><p style="margin:7px 0 0;font-size:12px;color:#615A4B;letter-spacing:1px">社区共建的 AI 评测平台</p></td></tr>
            <tr><td style="padding:28px;font-size:15px;line-height:1.8"><p style="margin:0 0 8px;font-size:11px;letter-spacing:2px;color:#AE3A20">账户与安全</p><h1 style="font-family:Georgia,'Songti SC',serif;font-size:24px;line-height:1.5;margin:0 0 24px;padding-bottom:14px;border-bottom:1px solid #B9B09C">%s</h1>%s</td></tr>
            <tr><td style="padding:20px 28px;border-top:1px solid #B9B09C;color:#615A4B;font-size:12px;line-height:1.8">如非本人发起，请忽略此邮件。OpenBenchHub 不会要求你通过邮件提供密码。<br><a href="%s" style="color:#AE3A20;text-decoration:underline">访问 OpenBenchHub</a><span> · 固定版本 · 公开规则 · 多维评价</span></td></tr>
            </table><p style="margin:14px 0 0;color:#615A4B;font-size:11px">OpenBenchHub · 这是一封系统邮件，请勿直接回复</p>
            </td></tr></table></body></html>
            """.formatted(escape(title),escape(home),escape(title.replace("OpenBenchHub ","")),content,escape(home));
    }
}
