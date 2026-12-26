package io.openbenchhub.execution;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.review.*;
import io.openbenchhub.submission.Submission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GraderService {
    private final Db db; private final Json json; private final Versions versions; private final Benchmarks benchmarks;
    private final Evaluations evaluations; private final Audit audit;
    public GraderService(Db db,Json json,Versions versions,Benchmarks benchmarks,Evaluations evaluations,Audit audit) { this.db=db;this.json=json;this.versions=versions;this.benchmarks=benchmarks;this.evaluations=evaluations;this.audit=audit; }
    public enum Runtime { PYTHON_312_V1, NODE_22_V1 }
    public enum AnswerType { DECIMAL, RATIONAL, EXACT_STRING }
    public record Question(@NotBlank @Pattern(regexp="[a-z][a-z0-9_]{0,39}") String id,
        @NotNull AnswerType type, @NotBlank @Size(max=1000) String expected,
        @NotNull @Size(max=40) String unit, @NotBlank @Size(max=60) String absoluteTolerance,
        @NotBlank @Size(max=60) String relativeTolerance, @Min(1) @Max(100) int weight) {}
    public record TestCase(@NotNull @Size(max=20000) String input,@NotNull @Size(max=20000) String expected,
        @Size(max=1000) String path,@Size(max=8) String method,@Min(100) @Max(599) Integer statusCode,
        @Size(max=10) Map<@NotBlank @Size(max=80) String,@NotNull @Size(max=1000) String> headers) {}
    public record Config(@NotNull BenchmarkSpec.EvaluationMode kind, Runtime runtime,
        @Min(1) @Max(30) int timeoutSeconds,@Min(64) @Max(512) int memoryMiB,
        @NotNull @Size(max=100) List<@Valid Question> questions,@NotNull @Size(max=100) List<@Valid TestCase> cases) {}
    public record PublicQuestion(String id,AnswerType type,String unit,String absoluteTolerance,String relativeTolerance,int weight) {}
    public record PublicConfig(String kind,Runtime runtime,int timeoutSeconds,int memoryMiB,int testCount,
        List<PublicQuestion> questions,String commitment,String comparison) {}
    public record QuestionResult(String id,String status,boolean accepted,int weight) {}
    @Transactional public PublicConfig configure(Actor actor,String id,Config config) {
        var version=versions.lock(id).orElseThrow(ApiException::missing); actor.requireOwner(benchmarks.findById(version.benchmarkId).orElseThrow().ownerId);
        if(!Set.of("DRAFT","REJECTED").contains(version.status)) throw ApiException.conflict("Grader changes require a draft version");
        var spec=json.read(version.specJson,BenchmarkSpec.class);
        if(spec.kind()==BenchmarkSpec.Kind.EXTERNAL_INDEX || spec.evaluation().mode()!=config.kind) throw ApiException.bad("Grader kind must match a runnable benchmark");
        validate(spec,config);
        String privateJson=json.write(Map.of("config",config,"nonce",Db.id())); String hash=Json.hash(privateJson);
        var pub=new PublicConfig(config.kind.name(),config.runtime,config.timeoutSeconds,config.memoryMiB,config.cases.size(),
            config.questions.stream().map(q->new PublicQuestion(q.id,q.type,q.unit,q.absoluteTolerance,q.relativeTolerance,q.weight)).toList(),hash,config.kind==BenchmarkSpec.EvaluationMode.HTTP_TESTS?"HTTP_STATUS_AND_JSON_STRUCTURE_OR_EXACT_UTF8_LF":"EXACT_UTF8_LF_NORMALIZED; mathematical unit strings match exactly; no implicit unit conversion");
        db.jdbc.update("insert into grader_configs values (?,?,?,?,?) on duplicate key update kind=values(kind),private_json=values(private_json),public_json=values(public_json),commitment=values(commitment)",id,config.kind.name(),privateJson,json.write(pub),hash);
        version.status="DRAFT"; version.evaluatorHash=hash; versions.saveAndFlush(version);
        audit.record(actor.id(),"GRADER_CONFIGURED",id,"Private tests omitted"); return pub;
    }
    public Config privateConfig(Actor actor,String id) {
        var v=versions.findById(id).orElseThrow(ApiException::missing); actor.requireOwner(benchmarks.findById(v.benchmarkId).orElseThrow().ownerId); return config(id);
    }
    public Config config(String id) { return json.read(json.tree(Db.str(db.one("select private_json from grader_configs where version_id=?",id),"private_json")).path("config").toString(),Config.class); }
    public PublicConfig publicConfig(String id) { return json.read(Db.str(db.one("select public_json from grader_configs where version_id=?",id),"public_json"),PublicConfig.class); }
    public boolean exists(String id) { return db.jdbc.queryForObject("select count(*) from grader_configs where version_id=?",Integer.class,id)>0; }
    public void clear(String id) { db.jdbc.update("delete from grader_configs where version_id=?",id); }
    public static boolean needs(BenchmarkSpec s) { return s.kind()!=BenchmarkSpec.Kind.EXTERNAL_INDEX && Set.of("MATH_STRUCTURED","HIDDEN_TESTS","HTTP_TESTS").contains(s.evaluation().mode().name()); }
    private void validate(BenchmarkSpec spec,Config c) {
        if(c.kind==BenchmarkSpec.EvaluationMode.MATH_STRUCTURED) {
            if(spec.category()!=BenchmarkSpec.Category.MATH || spec.output().kind()!=BenchmarkSpec.OutputKind.TEXT || c.questions.isEmpty() || !c.cases.isEmpty() || c.runtime!=null) throw ApiException.bad("Structured math needs text output and questions only");
            if(new HashSet<>(c.questions.stream().map(Question::id).toList()).size()!=c.questions.size()) throw ApiException.bad("Duplicate question IDs");
            for(var q:c.questions) {
                BigDecimal abs=decimal(q.absoluteTolerance),rel=decimal(q.relativeTolerance);
                if(abs.signum()<0 || rel.signum()<0 || rel.compareTo(BigDecimal.ONE)>0) throw ApiException.bad("Invalid tolerance");
                if(q.type==AnswerType.DECIMAL) decimal(q.expected);
                if(q.type==AnswerType.RATIONAL) fraction(q.expected);
                if(q.type!=AnswerType.DECIMAL && (abs.signum()!=0 || rel.signum()!=0)) throw ApiException.bad("Only decimal questions support tolerance");
            }
        } else {
            if(c.runtime==null || c.cases.isEmpty() || !c.questions.isEmpty() || spec.output().kind()!=BenchmarkSpec.OutputKind.FILES) throw ApiException.bad("Code graders require a runtime, files and hidden tests");
            if(c.kind==BenchmarkSpec.EvaluationMode.HIDDEN_TESTS && spec.category()!=BenchmarkSpec.Category.ALGORITHM || c.kind==BenchmarkSpec.EvaluationMode.HTTP_TESTS && spec.category()!=BenchmarkSpec.Category.BACKEND) throw ApiException.bad("Grader category mismatch");
            if(c.kind!=BenchmarkSpec.EvaluationMode.HIDDEN_TESTS && c.kind!=BenchmarkSpec.EvaluationMode.HTTP_TESTS) throw ApiException.bad("Unsupported grader");
            String entry=c.runtime==Runtime.PYTHON_312_V1?"main.py":"main.mjs";
            if(!spec.output().requiredFiles().contains(entry)) throw ApiException.bad("Runtime requires "+entry);
            for(var t:c.cases) if(c.kind==BenchmarkSpec.EvaluationMode.HTTP_TESTS) {
                if(t.path==null || !t.path.startsWith("/") || t.path.startsWith("//") || t.path.contains("#") || t.path.chars().anyMatch(ch->ch<=32 || ch>126) || !Set.of("GET","POST","PUT","DELETE","PATCH").contains(Objects.toString(t.method,"")) || t.statusCode==null) throw ApiException.bad("HTTP cases require a relative ASCII path, method and status code");
                if(t.headers!=null) for(var header:t.headers.entrySet()) if(!Set.of("content-type","idempotency-key","x-test").contains(header.getKey().toLowerCase(Locale.ROOT)) || header.getValue().chars().anyMatch(ch->ch<32 || ch>126)) throw ApiException.bad("Only Content-Type, Idempotency-Key and X-Test ASCII headers are supported");
            } else if(t.path!=null || t.method!=null || t.statusCode!=null || t.headers!=null) throw ApiException.bad("Algorithm cases use stdin and stdout only");
        }
        if(json.write(c).length()>500000) throw ApiException.bad("Grader configuration exceeds 500 KB");
    }
    public void evaluateMath(Submission s,BenchmarkVersion v) {
        var c=config(v.id); var results=new ArrayList<QuestionResult>();
        com.fasterxml.jackson.databind.JsonNode answers=null;
        try { answers=json.tree(s.textContent); if(!answers.isObject()) answers=null; } catch(Exception ignored) { }
        if(answers!=null) { var expected=new HashSet<>(c.questions.stream().map(Question::id).toList()); var fields=new HashSet<String>(); answers.fieldNames().forEachRemaining(fields::add); if(!expected.equals(fields)) answers=null; }
        int earned=0,total=0;
        for(var q:c.questions) {
            boolean ok=false,valid=false; total+=q.weight;
            try {
                var value=answers==null?null:answers.get(q.id);
                if(value!=null && value.isObject() && value.size()==2 && value.path("answer").isTextual() && value.path("unit").isTextual()) {
                    String actual=value.path("answer").asText(); valid=actual.length()<=1000;
                    if(valid) ok=switch(q.type) {
                        case EXACT_STRING -> actual.equals(q.expected);
                        case RATIONAL -> fraction(actual).equals(fraction(q.expected));
                        case DECIMAL -> decimal(actual).subtract(decimal(q.expected)).abs().compareTo(decimal(q.absoluteTolerance).max(decimal(q.relativeTolerance).multiply(decimal(q.expected).abs())))<=0;
                    };
                    ok &= value.path("unit").asText().equals(q.unit);
                }
            } catch(ApiException ex) { valid=false; }
            if(ok) earned+=q.weight; results.add(new QuestionResult(q.id,valid?"COMPLETED":"INVALID_OUTPUT",ok,q.weight));
        }
        var evaluation=new Evaluation(); evaluation.submissionId=s.id;evaluation.versionId=v.id;evaluation.evaluatorId="system:structured-math";
        evaluation.method="MATH_STRUCTURED_V1";evaluation.rubricHash=publicConfig(v.id).commitment; evaluation.status="COMPLETED";
        evaluation.score=BigDecimal.valueOf(earned).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(total),4,RoundingMode.HALF_UP);
        evaluation.detailsJson=json.write(Map.of("questions",results,"scope","Final answers only; proof and model identity are not verified")); evaluations.saveAndFlush(evaluation);db.rankingsChanged();
    }
    private static BigDecimal decimal(String v) {
        if(v==null || !v.matches("[+-]?(?:0|[1-9][0-9]{0,29})(?:\\.[0-9]{1,20})?")) throw ApiException.bad("Expected a bounded plain decimal"); return new BigDecimal(v);
    }
    private record Fraction(BigInteger numerator,BigInteger denominator) {}
    private static Fraction fraction(String v) {
        if(v==null || !v.matches("[+-]?[0-9]{1,60}(?:/[+-]?[0-9]{1,60})?")) throw ApiException.bad("Expected an integer or bounded integer fraction");
        String[] p=v.split("/"); BigInteger n=new BigInteger(p[0]),d=p.length==1?BigInteger.ONE:new BigInteger(p[1]);
        if(d.signum()==0) throw ApiException.bad("Zero denominator"); if(d.signum()<0){n=n.negate();d=d.negate();} BigInteger gcd=n.gcd(d);return new Fraction(n.divide(gcd),d.divide(gcd));
    }
}
