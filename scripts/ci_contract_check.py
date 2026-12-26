"""Compare committed OpenAPI with the freshly built service on isolated test MySQL."""
import json
from pathlib import Path
import subprocess
import time
import urllib.request
import uuid

ROOT=Path(__file__).resolve().parent.parent
name='obh-contract-'+uuid.uuid4().hex[:10]
started=False
try:
    subprocess.run(['docker','compose','--profile','test','run','--rm','-d','--name',name,'-p','127.0.0.1:18089:8080',
                    'verify','java','-jar','/workspace/target/openbenchhub-api-0.1.0-SNAPSHOT.jar',
                    '--spring.config.additional-location=file:/workspace/src/test/resources/application-test.yml'],cwd=ROOT,check=True)
    started=True
    for n in range(120):
        try:
            with urllib.request.urlopen('http://127.0.0.1:18089/v3/api-docs',timeout=5) as response: actual=json.load(response)
            break
        except Exception:time.sleep(1)
    else:raise RuntimeError('Isolated contract service did not start')
    expected=json.loads((ROOT/'contracts/openapi.json').read_text(encoding='utf-8-sig'))
    actual.pop('servers',None);expected.pop('servers',None)
    if actual!=expected:
        (ROOT/'.runtime').mkdir(exist_ok=True)
        (ROOT/'.runtime/actual-openapi.json').write_text(json.dumps(actual,indent=2))
        raise ValueError('OpenAPI differs from the running build; regenerate both contract files')
    print(json.dumps({'openapiMatchesRunningBuild':True,'database':'isolated test MySQL'}))
finally:
    if started:subprocess.run(['docker','stop',name],stdout=subprocess.DEVNULL,check=True)
