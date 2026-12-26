"""Isolated observability regression: privacy, log budgets, classifier and alert debounce."""
import gzip
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import json
import os
from pathlib import Path
import sys
import tempfile
import threading
import time
import operations
import traffic_telemetry as telemetry


def main():
    state={'healthy':True,'alerts':[],'redirect':False,'redirectHits':0}
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):pass
        def do_GET(self):
            self.send_response(200 if state['healthy'] else 503);self.end_headers()
        def do_POST(self):
            body=self.rfile.read(int(self.headers.get('Content-Length',0)))
            if self.path=='/redirect-target':state['redirectHits']+=1
            if state['redirect']:
                self.send_response(307);self.send_header('Location','/redirect-target');self.end_headers();return
            state['alerts'].append(json.loads(body));self.send_response(200);self.end_headers()
    server=ThreadingHTTPServer(('127.0.0.1',0),Handler);threading.Thread(target=server.serve_forever,daemon=True).start()
    runtime=Path(__file__).resolve().parent.parent/'.runtime';runtime.mkdir(exist_ok=True)
    checks=[]
    try:
        with tempfile.TemporaryDirectory(prefix='observability-',dir=runtime) as temp:
            root=Path(temp);hook=root/'hook.json';hook.write_text(json.dumps({'url':f'http://127.0.0.1:{server.server_port}/hook','headers':{'Authorization':'canary-secret'}}))
            cfg={'stateDirectory':str(root/'state'),'healthUrl':f'http://127.0.0.1:{server.server_port}/',
                 'internalHealthCommand':[sys.executable,'-c','print(\'{"status":"UP"}\')'],
                 'failureThreshold':2,'recoveryThreshold':2,'webhookFile':str(hook)}
            assert operations.monitor(cfg)['status']=='UP'
            state['healthy']=False
            assert operations.monitor(cfg)['suspectedScope']=='PUBLIC_PATH_FAILED';assert not state['alerts']
            assert operations.monitor(cfg)['delivery']=='SENT';assert len(state['alerts'])==1
            operations.monitor(cfg);assert len(state['alerts'])==1
            state['healthy']=True;operations.monitor(cfg);assert len(state['alerts'])==1
            assert operations.monitor(cfg)['delivery']=='SENT' and state['alerts'][-1]['status']=='UP'
            checks.append('Separate public/internal health; debounce failures/recovery and send transitions once')
            state['healthy']=False;state['redirect']=True;operations.monitor(cfg)
            assert operations.monitor(cfg)['delivery']=='FAILED' and state['redirectHits']==0
            checks.append('Webhook redirects cannot forward credentials')
            del cfg['webhookFile'];assert operations.monitor(cfg)['delivery']=='NOT_CONFIGURED'
            assert 'canary-secret' not in ''.join(p.read_text() for p in (root/'state').rglob('*.json*'))
            checks.append('Unconfigured delivery stays explicit; local history excludes credentials')
            logs=root/'logs';logs.mkdir();now=time.time();end=int(now//60)*60
            rows=[{'ts':end-20,'request':{'remote_ip':f'203.0.{n//254}.{n%254+1}','method':'GET','headers':{'Cookie':'canary-cookie'}},'endpoint':'/drafts/canary-capability/site/?token=canary-query','status':429,'size':10} for n in range(400)]
            rows.append({'ts':end-10,'request':{'remote_ip':'198.51.100.1','method':'POST'},'endpoint':'/api/v1/submissions/private-id','status':201,'size':5})
            (logs/'api-requests.json').write_text('\n'.join(json.dumps(row) for row in rows)+'\n')
            summary=telemetry.http_window(logs,end-60,end)
            assert summary['requests']==401 and summary['sourceCardinalityCapped'] and len(summary['topSources'])<=20
            encoded=json.dumps(summary);assert all(value not in encoded for value in ['canary-cookie','canary-capability','canary-query','private-id'])
            checks.append('HTTP groups exclude tokens, IDs, cookies and unbounded source cardinality')
            partial=telemetry.http_window(logs,end-60,end,budget=2048);assert partial['coverage']=='PARTIAL_BOUNDED_SCAN' and partial['scannedBytes']<=2048
            checks.append('Over-budget log scans are bounded and explicitly partial')
            (logs/'api-requests.json').unlink()
            with gzip.open(logs/'api-requests-fixture.json.gz','wt') as stream:stream.write(json.dumps(rows[-1])+'\n')
            assert telemetry.http_window(logs,end-60,end)['requests']==1
            checks.append('Rotated compressed access records are readable')
            proc=root/'proc';proc.mkdir();(proc/'stat').write_text('cpu 100 0 50 850 0 0 0 0\n');(proc/'meminfo').write_text('MemTotal: 1000 kB\nMemAvailable: 500 kB\n')
            net=root/'sys/class/net/eth0/statistics';net.mkdir(parents=True)
            for name in ['rx_bytes','tx_bytes','rx_packets','tx_packets']:(net/name).write_text('100')
            tc={'stateDirectory':str(root/'traffic-state'),'diskPath':str(root),'telemetryProcRoot':str(proc),'telemetrySysRoot':str(root/'sys'),'telemetryLogDirectory':str(logs),'telemetryGateStatus':False}
            assert telemetry.collect(tc,now=now)['collected'];assert not telemetry.collect(tc,now=now+1)['collected']
            for name in ['rx_bytes','tx_bytes','rx_packets','tx_packets']:(net/name).write_text('160')
            (proc/'stat').write_text('cpu 130 0 60 910 0 0 0 0\n')
            assert telemetry.collect(tc,now=now+60)['collected'];latest=json.loads((root/'traffic-state/traffic-latest.json').read_text())
            assert latest['host']['interfaces']['eth0']['bytesPerSecond']['in']==1 and latest['host']['cpuPercent']==40
            for name in ['rx_bytes','tx_bytes','rx_packets','tx_packets']:(net/name).write_text('1')
            telemetry.collect(tc,now=now+120);latest=json.loads((root/'traffic-state/traffic-latest.json').read_text());assert not latest['host']['interfaces']['eth0']['rateAvailable']
            checks.append('Host rates use deltas, avoid duplicate windows and mark reset counters unknown')
            history=root/'history';history.mkdir();untouched=history/'unrelated.txt';untouched.write_text('keep')
            for n in range(20):operations.append_history(history,'traffic',{'data':'x'*40000,'n':n},maximum=65536,keep=3)
            assert untouched.exists() and len(list(history.glob('traffic-*.jsonl')))==3 and sum(p.stat().st_size for p in history.glob('traffic-*.jsonl'))<3*65536
            checks.append('Retention bounds only collector files, preserving unrelated data')
    finally:server.shutdown();server.server_close()
    report={'checks':checks,'externalServicesUsed':False,'productionChanged':False}
    (runtime/'observability-check.json').write_text(json.dumps(report,indent=2));print(json.dumps(report))


if __name__=='__main__':main()
