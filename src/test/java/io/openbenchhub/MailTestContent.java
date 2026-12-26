package io.openbenchhub;
final class MailTestContent {
    private MailTestContent(){}
    static String plain(jakarta.mail.Part part)throws Exception{return find(part,"text/plain");}
    static String html(jakarta.mail.Part part)throws Exception{return find(part,"text/html");}
    private static String find(jakarta.mail.Part part,String type)throws Exception{
        if(part.isMimeType(type))return part.getContent().toString();
        if(part.getContent() instanceof jakarta.mail.Multipart parts)for(int i=0;i<parts.getCount();i++){String text=find(parts.getBodyPart(i),type);if(text!=null)return text;}
        return null;
    }
}
