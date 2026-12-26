"""Actual Nginx checks in a network-disabled fixture; never sends production requests."""
import argparse
import json
from pathlib import Path
import subprocess
import tempfile
import time
import uuid

ROOT=Path(__file__).resolve().parent.parent
IMAGE='nginx:1.28-alpine@sha256:a8b39bd9cf0f83869a2162827a0caf6137ddf759d50a171451b335cecc87d236'


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--python-image',required=True);args=parser.parse_args()
    name='obh-gate-check-'+uuid.uuid4().hex[:12];runtime=ROOT/'.runtime';runtime.mkdir(exist_ok=True);created=False
    with tempfile.TemporaryDirectory(prefix='request-gate-check-',dir=runtime) as directory:
        folder=Path(directory).resolve();assert folder.parent==runtime.resolve()
        source=(ROOT/'infra/request-gate.conf.template').read_text(encoding='utf-8')
        for target in ['api:8080','preview:8081','frontend:8080']:source=source.replace('http://'+target,'http://127.0.0.1:8084')
        source+='''
server { listen 127.0.0.1:8084; access_log off; error_log /dev/null crit;
    location / { default_type application/json; add_header Set-Cookie "fixture=only";
        return 200 '{"auth":"$http_authorization","cookie":"$http_cookie"}'; }
}
'''
        config=folder/'default.conf.template';config.write_text(source,encoding='utf-8')
        try:
            subprocess.run(['docker','run','-d','--name',name,'--label','io.openbenchhub.purpose=request-gate-check','--network','none',
                '--memory','96m','--cpus','0.5','--pids-limit','32','--log-opt','max-size=1m','--log-opt','max-file=1',
                '-e','EDGE_IP=127.0.0.1','-e','NGINX_ENVSUBST_FILTER=^EDGE_IP$',
                '-v',str(config)+':/etc/nginx/templates/default.conf.template:ro',IMAGE],check=True,capture_output=True)
            created=True
            for _ in range(30):
                r=subprocess.run(['docker','exec',name,'wget','-qO-','http://127.0.0.1:8083/healthz'],capture_output=True)
                if r.returncode==0:break
                time.sleep(.2)
            else:raise RuntimeError('Isolated gate did not become healthy')
            code=r'''
import http.client,json,concurrent.futures,time
def request(path='/api/v1/catalog',client='198.51.100.1',source='127.0.0.1',port=8080,headers=None):
 c=http.client.HTTPConnection('127.0.0.1',port,timeout=5,source_address=(source,0))
 values={} if client is None else {'X-OBH-Client-IP':client}
 values.update(headers or {});c.request('GET',path,headers=values);r=c.getresponse()
 result=(r.status,dict(r.getheaders()),r.read().decode());c.close();return result
checks=[]
assert request()[0]==200 and request(port=8082)[0]==200;checks.append('API and frontend forwarding')
headers={'Authorization':'Bearer fixture-token','Cookie':'fixture-cookie'}
assert json.loads(request(headers=headers)[2])=={'auth':'Bearer fixture-token','cookie':'fixture-cookie'};checks.append('API session and authorization preserved')
preview=request(port=8081,headers=headers)
assert json.loads(preview[2])=={'auth':'','cookie':''} and 'Set-Cookie' not in preview[1];checks.append('Preview strips credentials and response cookies')
assert request(client=None)[0]==400 and request(source='127.0.0.2')[0]==403;checks.append('Non-ingress source and missing client identity rejected')
with concurrent.futures.ThreadPoolExecutor(max_workers=20) as pool:
 rows=list(pool.map(lambda _:request('/public-page/rankings',client='198.51.100.7'),range(40)))
codes=[r[0] for r in rows];limited=next(r for r in rows if r[0]==429)
assert 200 in codes and all(c in [200,429] for c in codes)
assert limited[1]['Retry-After']=='2' and json.loads(limited[2])['code']=='INGRESS_RATE_LIMITED';checks.append('Single-client expensive reads limited with retry guidance')
time.sleep(2.2);assert request('/public-page/rankings',client='198.51.100.7')[0]==200;checks.append('Rate budget recovers')
with concurrent.futures.ThreadPoolExecutor(max_workers=20) as pool:
 rows=list(pool.map(lambda n:request('/api/v1/rankings/live',client='198.51.100.'+str(n+30)),range(40)))
assert any(r[0]==429 for r in rows);assert request(client='198.51.100.250')[0]==200;checks.append('Global expensive budget protects unrelated API reads')
request('/drafts/fixture-path/site/?token=fixture-query',headers=headers)
c=http.client.HTTPConnection('127.0.0.1',8083,timeout=5);c.request('GET','/status');r=c.getresponse();assert r.status==200 and b'Active connections:' in r.read();c.close();checks.append('Private status counter available')
print(json.dumps({'checks':checks,'singleClientSample':{'200':codes.count(200),'429':codes.count(429)},'productionRequests':False}))
'''
            run=subprocess.run(['docker','run','--rm','--network','container:'+name,'--memory','96m','--pids-limit','32','--entrypoint','python',args.python_image,'-c',code],capture_output=True,text=True)
            if run.returncode:raise RuntimeError(run.stderr[-2500:])
            result=json.loads(run.stdout)
            log=subprocess.run(['docker','logs',name],capture_output=True,text=True)
            assert not any(value in log.stdout+log.stderr for value in ['fixture-path','fixture-query','fixture-token','fixture-cookie'])
            result['capabilityAndCredentialLogPrivacy']=True
            (runtime/'request-gate-check.json').write_text(json.dumps(result,indent=2));print(json.dumps(result))
        finally:
            if created:
                label=subprocess.check_output(['docker','inspect','-f','{{index .Config.Labels "io.openbenchhub.purpose"}}',name]).decode().strip()
                if label!='request-gate-check':raise RuntimeError('Refusing to remove an unowned fixture container')
                subprocess.run(['docker','rm','-f',name],check=True,capture_output=True)


if __name__=='__main__':main()
