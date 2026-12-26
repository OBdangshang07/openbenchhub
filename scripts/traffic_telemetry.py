"""Bounded host and HTTP evidence. Does not send alerts or execute user artifacts."""
import argparse
from collections import Counter
from datetime import datetime, timezone
import gzip
import ipaddress
import json
import math
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from operations import append_history, write_json


def route_group(value):
    # Paths may contain capabilities; retain only known route groups, never IDs.
    path = str(value).split('?', 1)[0][:512]
    if path.startswith('/assets/'): return '/assets/{file}'
    if path.startswith('/public-page/'):
        section = path[len('/public-page/'):].split('/', 1)[0]
        return '/public-page/'+(section if section in {'', 'rankings', 'explore', 'agent', 'b', 'models', 'suites', 'collections', 'submissions'} else '{other}')
    if path.startswith('/api/v1/'):
        section = path[len('/api/v1/'):].split('/', 1)[0]
        allowed = {'auth', 'agent', 'admin', 'rankings', 'benchmarks', 'versions', 'submissions', 'assets', 'image-uploads', 'model-identities', 'notifications', 'engagement', 'catalog', 'suites', 'me', 'releases'}
        return '/api/v1/'+(section if section in allowed else '{other}')
    return path if path in {'/', '/robots.txt', '/sitemap.xml', '/agent.md', '/favicon.svg'} else '/{other}'


def http_window(directory, start, end, budget=8*1024*1024):
    result = {'windowStartUtc': datetime.fromtimestamp(start, timezone.utc).isoformat(),
              'windowEndUtc': datetime.fromtimestamp(end, timezone.utc).isoformat(),
              'coverage': 'COMPLETE_RETAINED_WINDOW', 'requests': 0, 'bytes': 0}
    directory = Path(directory)
    if not directory.is_dir():
        return {**result, 'coverage': 'LOG_UNAVAILABLE'}
    candidates=[]
    for path in directory.glob('api-requests*'):
        try:
            if path.is_file() and not path.is_symlink() and path.name.endswith(('.json','.json.gz')) and path.stat().st_mtime>=start-120:
                candidates.append((path.stat().st_mtime,path))
        except OSError:pass  # A rotation between stat calls is not a collector crash.
    paths=[path for _,path in sorted(candidates,reverse=True)[:8]]
    statuses, sources, groups, methods = Counter(), Counter(), Counter(), Counter()
    scanned=0;truncated=False;invalid=0
    for path in paths:
        if scanned >= budget:
            truncated=True;break
        if path.suffix != '.gz' and path.with_suffix(path.suffix+'.gz').exists(): continue
        opener = gzip.open if path.suffix == '.gz' else open
        try:
            with opener(path, 'rb') as stream:
                if path.suffix != '.gz' and path.stat().st_size > budget-scanned:
                    stream.seek(path.stat().st_size-(budget-scanned));stream.readline(65537);truncated=True
                while scanned < budget:
                    line=stream.readline(min(65537, budget-scanned))
                    if not line:break
                    scanned+=len(line)
                    if not line.endswith(b'\n') or len(line)>65536:
                        invalid+=1;truncated=True;continue
                    try:
                        row=json.loads(line);stamp=row.get('ts')
                        if not isinstance(stamp, (float,int)) or not math.isfinite(stamp) or not start <= stamp < end:continue
                        request=row.get('request',{});status=int(row.get('status',0))
                        if not 100<=status<=599:continue
                        source=str(ipaddress.ip_address(request.get('client_ip') or request.get('remote_ip')))
                        source=source if source in sources or len(sources)<256 else '{other}'
                        group=route_group(row.get('endpoint',''))
                        method=request.get('method','OTHER');method=method if method in {'GET','HEAD','POST','PUT','PATCH','DELETE','OPTIONS'} else 'OTHER'
                        statuses[str(status)]+=1;sources[source]+=1;groups[group]+=1;methods[method]+=1
                        result['requests']+=1;result['bytes']+=max(0,min(1024**3,int(row.get('size',0))))
                    except (ValueError,TypeError,KeyError,AttributeError):invalid+=1
                if scanned>=budget:truncated=True
        except (OSError,EOFError):truncated=True
    if truncated:result['coverage']='PARTIAL_BOUNDED_SCAN'
    result.update(scannedBytes=scanned,invalidRecords=invalid,statuses=dict(statuses),methods=dict(methods),
                  topSources=sources.most_common(20),routeGroups=groups.most_common(20),
                  sourceCardinalityCapped='{other}' in sources,requestsPerSecond=round(result['requests']/max(1,end-start),3))
    return result


def number(path):
    try:return int(Path(path).read_text()[:64].strip())
    except (OSError,ValueError):return None


def host_sample(cfg, previous, now):
    proc=Path(cfg.get('telemetryProcRoot','/proc'));sys=Path(cfg.get('telemetrySysRoot','/sys'))
    cpu=[int(x) for x in (proc/'stat').read_text().splitlines()[0].split()[1:9]]
    memory={parts[0].rstrip(':'):int(parts[1]) for line in (proc/'meminfo').read_text().splitlines() if len(parts:=line.split())>=2 and parts[1].isdigit()}
    elapsed=now-previous.get('sampleEpoch',now);old=previous.get('host',{});old_cpu=old.get('cpuCounters',[])
    cpu_percent=None
    if elapsed>0 and len(old_cpu)==len(cpu) and sum(cpu)>sum(old_cpu) and all(a>=b for a,b in zip(cpu,old_cpu)):
        total=sum(cpu)-sum(old_cpu);idle=cpu[3]+cpu[4]-old_cpu[3]-old_cpu[4]
        cpu_percent=round(100*(1-idle/total),2)
    interfaces={}
    names=cfg.get('telemetryInterfaces',['eth0'])
    if not isinstance(names,list) or len(names)>4:raise ValueError('Bounded interface list required')
    for name in names:
        if not re.fullmatch(r'[A-Za-z0-9_.:-]{1,32}',name):raise ValueError('Invalid interface name')
        counters={key:number(sys/'class/net'/name/'statistics'/key) for key in ['rx_bytes','tx_bytes','rx_packets','tx_packets']}
        before=old.get('interfaces',{}).get(name,{}).get('counters',{})
        valid=elapsed>0 and all(value is not None and before.get(key) is not None and value>=before[key] for key,value in counters.items())
        rates={key:round((value-before[key])/elapsed,3) if valid else None for key,value in counters.items()}
        interfaces[name]={'counters':counters,'bytesPerSecond':{'in':rates['rx_bytes'],'out':rates['tx_bytes']},
                          'packetsPerSecond':{'in':rates['rx_packets'],'out':rates['tx_packets']},'rateAvailable':valid}
    used=shutil.disk_usage(cfg.get('diskPath','/opt/openbenchhub'))
    filesystem=os.statvfs(cfg.get('diskPath','/opt/openbenchhub')) if hasattr(os,'statvfs') else None
    return {'cpuCounters':cpu,'cpuPercent':cpu_percent,'interfaces':interfaces,
            'memoryTotalBytes':memory.get('MemTotal',0)*1024,'memoryAvailableBytes':memory.get('MemAvailable',0)*1024,
            'diskTotalBytes':used.total,'diskFreeBytes':used.free,
            'inodesFree':filesystem.f_favail if filesystem else None,'inodesTotal':filesystem.f_files if filesystem else None,
            'conntrackCount':number(proc/'sys/net/netfilter/nf_conntrack_count'),
            'conntrackMax':number(proc/'sys/net/netfilter/nf_conntrack_max')}


def gate_sample():
    try:
        r=subprocess.run(['docker','exec','openbenchhub-request-gate-1','wget','-qO-','http://127.0.0.1:8083/status'],capture_output=True,timeout=4)
        text=r.stdout.decode();counts=re.search(r'\n\s*(\d+)\s+(\d+)\s+(\d+)\s*\n',text)
        active=re.search(r'Active connections:\s*(\d+)',text)
        if r.returncode or not counts or not active:raise ValueError('Status unavailable')
        return {'available':True,'activeConnections':int(active[1]),'accepted':int(counts[1]),'handled':int(counts[2]),'requests':int(counts[3])}
    except Exception:return {'available':False}


def collect(cfg, now=None):
    now=time.time() if now is None else now;end=int(now//60)*60;start=end-60
    root=Path(cfg['stateDirectory']);latest=root/'traffic-latest.json'
    previous=json.loads(latest.read_text()) if latest.exists() else {}
    if previous.get('windowEndEpoch')==end:return {'collected':False,'reason':'SAME_COMPLETED_WINDOW'}
    http=http_window(cfg.get('telemetryLogDirectory','/var/lib/docker/volumes/openbenchhub_caddy-data/_data/security'),start,end)
    gate=gate_sample() if cfg.get('telemetryGateStatus',True) else {'available':False}
    last=previous.get('gate',{}).get('requests')
    gate['requestsSincePreviousSample']=gate['requests']-last if gate.get('available') and last is not None and gate['requests']>=last else None
    sample={'sampleEpoch':now,'windowEndEpoch':end,'sampledAtUtc':datetime.fromtimestamp(now,timezone.utc).isoformat(),
            'host':host_sample(cfg,previous,now),'http':http,'gate':gate,
            'missedWindows':max(0,(end-previous.get('windowEndEpoch',end))//60-1),
            'scope':'Local host and retained HTTP evidence; packets dropped upstream are not observable here.'}
    write_json(latest,sample);append_history(root/'history','traffic',sample,maximum=4*1024*1024,keep=8)
    return {'collected':True,'windowEndUtc':http['windowEndUtc'],'httpRequests':http['requests'],'coverage':http['coverage'],'hostMetricsCollected':True}


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--config',required=True)
    args=parser.parse_args();print(json.dumps(collect(json.loads(Path(args.config).read_text()))))
