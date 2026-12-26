package io.openbenchhub.ranking;

import io.openbenchhub.common.*;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Public computed DTOs only. A revision is read inside the caller's DB snapshot;
 * a load from an older transaction cannot populate a newer revision's entry. */
@Component
public class RankingReadCache {
    private static final long TTL_NANOS=TimeUnit.SECONDS.toNanos(5);
    private static final int MAX_ENTRIES=64,MAX_BYTES=8*1024*1024,MAX_VALUE_BYTES=2*1024*1024;
    private record Key(String type,String operation,String parameters,long revision) {}
    private static final class Entry {
        final CompletableFuture<String> result=new CompletableFuture<>();
        long expires=Long.MAX_VALUE;int bytes;
    }
    private final Db db;private final Json json;private final MeterRegistry meters;private final boolean enabled;
    private final LinkedHashMap<Key,Entry> entries=new LinkedHashMap<>(16,.75f,true);
    private final Semaphore loads=new Semaphore(2);
    private final ThreadLocal<Boolean> loading=ThreadLocal.withInitial(()->false);
    private int bytes;
    public RankingReadCache(Db db,Json json,MeterRegistry meters,@Value("${app.ranking-read-cache-enabled:true}") boolean enabled){this.db=db;this.json=json;this.meters=meters;this.enabled=enabled;}
    private void count(String outcome){meters.counter("obh.rankings.cache","outcome",outcome).increment();}
    public <T> T get(String operation,Class<T> type,Supplier<T> loader,Object... parameters){
        // Writable/nested non-snapshot transactions must never publish private or uncommitted data.
        if(!enabled||loading.get()||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_REPEATABLE_READ)){
            count("bypass");return loader.get();
        }
        String args=json.canonical(Arrays.asList(parameters));
        if(args.length()>8192){count("bypass");return loader.get();}
        long revision=db.jdbc.queryForObject("select sum(revision) from ranking_read_revision",Long.class);
        Key key=new Key(type.getName(),operation,args,revision);Entry entry;boolean produce=false;
        synchronized(entries){
            long now=System.nanoTime();
            for(var it=entries.entrySet().iterator();it.hasNext();){var value=it.next().getValue();if(value.expires<=now){bytes-=value.bytes;it.remove();}}
            entry=entries.get(key);
            if(entry==null){
                for(var it=entries.entrySet().iterator();entries.size()>=MAX_ENTRIES&&it.hasNext();){var value=it.next().getValue();if(value.result.isDone()){bytes-=value.bytes;it.remove();}}
                if(entries.size()>=MAX_ENTRIES)throw limited();
                entry=new Entry();entries.put(key,entry);produce=true;
            }else count(entry.result.isDone()?"hit":"joined");
        }
        if(produce){
            if(!loads.tryAcquire()){synchronized(entries){entries.remove(key);}var failure=limited();entry.result.completeExceptionally(failure);throw failure;}
            loading.set(true);count("miss");
            try{
                T value=loader.get();String encoded=json.write(value);int size=encoded.getBytes(StandardCharsets.UTF_8).length;
                synchronized(entries){
                    if(size>MAX_VALUE_BYTES){entries.remove(key);count("oversize");}
                    else{
                        for(var it=entries.entrySet().iterator();bytes+size>MAX_BYTES&&it.hasNext();){var candidate=it.next();if(!candidate.getKey().equals(key)&&candidate.getValue().result.isDone()){bytes-=candidate.getValue().bytes;it.remove();}}
                        entry.bytes=size;bytes+=size;entry.expires=System.nanoTime()+TTL_NANOS;
                    }
                }
                entry.result.complete(encoded);
                return value;
            }catch(RuntimeException|Error ex){synchronized(entries){if(entries.remove(key,entry))bytes-=entry.bytes;}entry.result.completeExceptionally(ex);throw ex;}
            finally{loading.remove();loads.release();}
        }
        try{return json.read(entry.result.get(10,TimeUnit.SECONDS),type);}
        catch(InterruptedException ex){Thread.currentThread().interrupt();throw limited();}
        catch(TimeoutException ex){throw limited();}
        catch(ExecutionException ex){if(ex.getCause() instanceof RuntimeException cause)throw cause;if(ex.getCause() instanceof Error cause)throw cause;throw new IllegalStateException(ex.getCause());}
    }
    private ApiException limited(){count("rejected");return ApiException.rateLimited(1);}
}
