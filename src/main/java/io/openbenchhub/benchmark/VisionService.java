package io.openbenchhub.benchmark;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import io.openbenchhub.storage.*;
import io.openbenchhub.submission.Submission;
import io.openbenchhub.review.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VisionService {
    private final Db db;private final Json json;private final Versions versions;private final Benchmarks benchmarks;private final ImageSets images;private final Evaluations evaluations;private final Audit audit;
    public VisionService(Db db,Json json,Versions versions,Benchmarks benchmarks,ImageSets images,Evaluations evaluations,Audit audit){this.db=db;this.json=json;this.versions=versions;this.benchmarks=benchmarks;this.images=images;this.evaluations=evaluations;this.audit=audit;}
    public record ImageRef(String assetId,String imageId,String sha256,String filename) {}
    public record Case(String id,String prompt,List<ImageRef> images) {}
    public record Definition(BenchmarkSpec.VisionTask task,BenchmarkSpec.DatasetMode datasetMode,List<Case> cases,String answerFormat) {}
    public record Key(@NotEmpty @Size(max=500) Map<@Pattern(regexp="case-[0-9]{4}") String,@NotEmpty @Size(max=10) List<@NotBlank @Size(max=2000) String>> answers,boolean caseSensitive) {}
    public Definition definition(BenchmarkSpec spec){
        if(spec.vision()==null)throw ApiException.bad("不是多模态基准");var refs=new ArrayList<ImageRef>();
        for(String id:spec.resourceIds()){var info=images.info(id);if(info==null)throw ApiException.bad("多模态题图请使用图片集上传入口");for(var item:images.manifest(id).items())refs.add(new ImageRef(id,item.id(),item.sha256(),item.filename()));}
        if(refs.size()>500)throw ApiException.bad("一个基准最多500张题图，请拆分为基准集");
        var cases=new ArrayList<Case>();if(spec.vision().datasetMode()==BenchmarkSpec.DatasetMode.PER_IMAGE){for(int i=0;i<refs.size();i++)cases.add(new Case("case-%04d".formatted(i+1),spec.prompt(),List.of(refs.get(i))));}
        else cases.add(new Case("case-0001",spec.prompt(),refs));
        if(cases.size()>500)throw ApiException.bad("一个基准最多500道图片题，请拆分基准集");
        return new Definition(spec.vision().task(),spec.vision().datasetMode(),cases,spec.evaluation().mode()==BenchmarkSpec.EvaluationMode.IMAGE_ANSWERS?"JSON object mapping each case ID to a string answer; omitted cases remain unscored and the submission is partial.":"Follow the frozen output specification. Input images are originals, not thumbnails.");
    }
    public Definition detail(Actor actor,String id){var v=versions.findById(id).orElseThrow(ApiException::missing);var b=benchmarks.findById(v.benchmarkId).orElseThrow();if(actor==null||!actor.admin()&&!actor.id().equals(b.ownerId)){if(!v.status.equals("PUBLISHED")||!b.active)throw ApiException.missing();}return definition(json.read(v.specJson,BenchmarkSpec.class));}
    public void validate(BenchmarkSpec spec){
        if(spec.kind()==BenchmarkSpec.Kind.EXTERNAL_INDEX)return;
        if(spec.category()!=BenchmarkSpec.Category.MULTIMODAL){if(spec.vision()!=null||spec.output().kind()==BenchmarkSpec.OutputKind.IMAGE_SET||spec.evaluation().mode()==BenchmarkSpec.EvaluationMode.IMAGE_ANSWERS)throw ApiException.bad("图片集和图片判题需要多模态领域");return;}
        var v=spec.vision();if(v==null)throw ApiException.bad("请选择多模态任务类型");
        if(v.task()==BenchmarkSpec.VisionTask.IMAGE_UNDERSTANDING&&spec.output().kind()!=BenchmarkSpec.OutputKind.TEXT)throw ApiException.bad("图片理解需要文本答案");
        if(v.task()!=BenchmarkSpec.VisionTask.IMAGE_UNDERSTANDING&&spec.output().kind()!=BenchmarkSpec.OutputKind.IMAGE_SET)throw ApiException.bad("生图或编辑需要图片集作品");
        if(spec.output().kind()==BenchmarkSpec.OutputKind.IMAGE_SET&&!spec.output().requiredFiles().isEmpty())throw ApiException.bad("图片集无需配置必交文件名，请将文件要求写入提示词。");
        if(v.task()!=BenchmarkSpec.VisionTask.IMAGE_GENERATION&&spec.resourceIds().isEmpty())throw ApiException.bad("请上传题目图片集");
        if(v.task()==BenchmarkSpec.VisionTask.IMAGE_GENERATION&&v.datasetMode()==BenchmarkSpec.DatasetMode.PER_IMAGE)throw ApiException.bad("无参考图的生图任务请选择整组模式");
        if(!Set.of(BenchmarkSpec.EvaluationMode.HUMAN_PAIRWISE,BenchmarkSpec.EvaluationMode.HUMAN_RUBRIC,BenchmarkSpec.EvaluationMode.IMAGE_ANSWERS).contains(spec.evaluation().mode()))throw ApiException.bad("多模态仅支持人工评分、匿名对比或图片标准答案");
        if(spec.evaluation().mode()==BenchmarkSpec.EvaluationMode.IMAGE_ANSWERS&&v.task()!=BenchmarkSpec.VisionTask.IMAGE_UNDERSTANDING)throw ApiException.bad("标准答案仅用于图片理解");
        if(v.task()==BenchmarkSpec.VisionTask.IMAGE_EDIT&&v.datasetMode()!=BenchmarkSpec.DatasetMode.GROUP)throw ApiException.bad("首版图片编辑采用整组对照；多道编辑任务请用基准集组合");
        definition(spec);
    }
    private BenchmarkVersion owned(Actor actor,String id,boolean mutable){actor.requireScope("benchmarks:write");var v=mutable?versions.lock(id).orElseThrow(ApiException::missing):versions.findById(id).orElseThrow(ApiException::missing);actor.requireOwner(benchmarks.findById(v.benchmarkId).orElseThrow().ownerId);if(mutable&&!Set.of("DRAFT","REJECTED").contains(v.status))throw ApiException.conflict("已送审或已发布版本不能修改答案");return v;}
    @Transactional public void key(Actor actor,String id,Key key){var v=owned(actor,id,true);var spec=json.read(v.specJson,BenchmarkSpec.class);if(spec.evaluation().mode()!=BenchmarkSpec.EvaluationMode.IMAGE_ANSWERS)throw ApiException.bad("未选择图片标准答案判分");var ids=new HashSet<>(definition(spec).cases().stream().map(Case::id).toList());if(!key.answers.keySet().equals(ids))throw ApiException.bad("每道图片题都需要配置标准答案");v.answerKeyJson=json.write(Map.of("key",key,"nonce",UUID.randomUUID().toString()));v.evaluatorHash=Json.hash(v.answerKeyJson);versions.saveAndFlush(v);audit.record(actor.id(),"IMAGE_ANSWER_KEY_CONFIGURED",id,"Private answers omitted");}
    public Key key(Actor actor,String id){var v=owned(actor,id,false);if(json.read(v.specJson,BenchmarkSpec.class).evaluation().mode()!=BenchmarkSpec.EvaluationMode.IMAGE_ANSWERS||v.answerKeyJson==null)throw ApiException.missing();return json.read(json.tree(v.answerKeyJson).path("key").toString(),Key.class);}
    private String normalized(String value,boolean sensitive){String s=java.text.Normalizer.normalize(value.strip(),java.text.Normalizer.Form.NFKC);return sensitive?s:s.toLowerCase(Locale.ROOT);}
    public void evaluate(Submission submission,BenchmarkVersion version){var key=json.read(json.tree(version.answerKeyJson).path("key").toString(),Key.class);var rows=new ArrayList<Map<String,Object>>();int scored=0,passed=0;boolean invalid=false;
        com.fasterxml.jackson.databind.JsonNode answers;try{answers=json.tree(submission.textContent);}catch(Exception ex){answers=null;}
        if(answers==null||!answers.isObject())invalid=true;
        if(!invalid){var fieldNames=new HashSet<String>();answers.fieldNames().forEachRemaining(fieldNames::add);if(!key.answers.keySet().containsAll(fieldNames))invalid=true;}
        for(var entry:key.answers.entrySet()){var answer=answers==null?null:answers.get(entry.getKey());if(answer==null||answer.isNull()||answer.isTextual()&&answer.asText().isBlank()){rows.add(Map.of("id",entry.getKey(),"status","MISSING"));continue;}if(!answer.isTextual()||answer.asText().length()>2000){invalid=true;continue;}
            boolean correct=entry.getValue().stream().anyMatch(s->normalized(s,key.caseSensitive).equals(normalized(answer.asText(),key.caseSensitive)));scored++;if(correct)passed++;rows.add(Map.of("id",entry.getKey(),"status",correct?"CORRECT":"INCORRECT","score",correct?100:0));}
        var e=new Evaluation();e.submissionId=submission.id;e.versionId=version.id;e.evaluatorId=submission.ownerId;e.method="IMAGE_ANSWERS_V1";e.rubricHash=version.evaluatorHash;e.status=invalid?"INVALID_OUTPUT":scored<key.answers.size()?"PARTIAL":"COMPLETED";
        e.score=invalid||scored==0?null:BigDecimal.valueOf(passed*100L).divide(BigDecimal.valueOf(scored),4,RoundingMode.HALF_UP);
        e.detailsJson=json.write(Map.of("cases",rows,"answered",scored,"total",key.answers.size(),"coverage",(double)scored/key.answers.size(),"interpretation","Missing answers are not zero. Partial results have no complete-test leaderboard score."));evaluations.saveAndFlush(e);
    }
}
