"""Fingerprint business records without printing credentials or changing business rows."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/model-profile-20260924'
COLUMNS={
    'user_accounts':['id','login','password_hash','role','disabled'],
    'assets':['id','sha256','size_bytes','owner_id'],
    'benchmarks':['id','owner_id','slug','active'],
    'benchmark_versions':['id','benchmark_id','number','status','manifest_hash','spec_json'],
    'submissions':['id','version_id','owner_id','status','content_hash','run_config_json','text_content','asset_id'],
    'evaluations':['id','submission_id','method','score','details_json'],
    'benchmark_suites':['id','definition_json','definition_hash','status'],
    'ranking_snapshots':['id','definition_hash','definition_json','community_json','platform_json','evidence_json'],
}


def inventory():
    result={}
    for table,columns in COLUMNS.items():
        values=','.join("'"+c+"',"+c for c in columns)
        sql=f"SELECT id,SHA2(CAST(JSON_OBJECT({values}) AS CHAR),256) FROM {table} ORDER BY id"
        rows=subprocess.check_output(['docker','compose','exec','-T','mysql','sh','-c','MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" --batch --skip-column-names "$MYSQL_DATABASE"'],input=sql.encode(),cwd=ROOT).decode().splitlines()
        result[table]={'count':len(rows),'fingerprint':hashlib.sha256('\n'.join(rows).encode()).hexdigest()}
    return result


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase',choices=['before','after'])
    args=parser.parse_args()
    result=inventory()
    WORK.mkdir(parents=True,exist_ok=True)
    (WORK/('business-'+args.phase+'.json')).write_text(json.dumps(result,indent=2),encoding='utf-8')
    if args.phase=='after':
        prior=json.loads((WORK/'business-before.json').read_text())
        assert result==prior,'Business fingerprints changed; inspect before declaring migration preserved records'
    print(json.dumps({'phase':args.phase,'counts':{k:v['count'] for k,v in result.items()},'unchanged':args.phase=='after'}))
