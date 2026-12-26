"""Exercise V9 -> V10 against disposable schemas on the isolated real MySQL test service."""
from pathlib import Path
import json
import re
import subprocess
import uuid

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/super-admin-20260925'

def sql(text):
    return subprocess.check_output(['docker','compose','--profile','test','exec','-T','test-db','sh','-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot --batch --skip-column-names'], input=text.encode(), cwd=ROOT).decode()

def main():
    schema='obh_role_upgrade_'+uuid.uuid4().hex
    assert re.fullmatch(r'obh_role_upgrade_[a-f0-9]{32}',schema)
    sql('CREATE DATABASE '+schema+';')
    try:
        migrations=ROOT/'src/main/resources/db/migration'
        before=sorted((p for p in migrations.glob('V*__*.sql') if int(p.name.split('__')[0][1:])<10),key=lambda p:int(p.name.split('__')[0][1:]))
        sql('USE '+schema+';\n'+'\n'.join(p.read_text(encoding='utf-8') for p in before))
        sql('USE '+schema+""";
INSERT INTO user_accounts(id,created_at,login,password_hash,role,disabled,display_name) VALUES
('original',NOW(),'original','unused','ADMIN',FALSE,'Original owner'),
('later',NOW(),'later','unused','ADMIN',FALSE,'Later bootstrap'),
('disabled',NOW(),'disabled','unused','ADMIN',TRUE,'Disabled bootstrap'),
('ordinary',NOW(),'ordinary','unused','ADMIN',FALSE,'Ordinary admin'),
('user',NOW(),'user','unused','USER',FALSE,'Ordinary user');
INSERT INTO audit_events(id,created_at,actor_id,action,subject_id,note) VALUES
('a1','2026-01-01','disabled','ADMIN_BOOTSTRAPPED','disabled','fixture'),
('a2','2026-01-02','original','ADMIN_BOOTSTRAPPED','original','fixture'),
('a3','2026-01-03','later','ADMIN_BOOTSTRAPPED','later','fixture');
""")
        migration=(migrations/'V10__super_administrator.sql').read_text()
        for _ in range(2):
            sql('USE '+schema+';\n'+migration)
            rows=dict(line.split('\t') for line in sql('USE '+schema+'; SELECT id,role FROM user_accounts;').splitlines())
            assert rows=={'original':'SUPER_ADMIN','later':'ADMIN','disabled':'ADMIN','ordinary':'ADMIN','user':'USER'},rows
            assert sql('USE '+schema+"; SELECT COUNT(*) FROM audit_events WHERE action='SUPER_ADMIN_MIGRATED';").strip()=='1'
        report={'passed':True,'checks':['V1-V9 schema upgrade on real isolated MySQL','Only earliest active deployment-created administrator upgraded','Disabled bootstrap, later administrators and users unchanged','Migration replay does not duplicate elevation or audit'],'productionTouched':False}
        WORK.mkdir(parents=True,exist_ok=True)
        (WORK/'migration-verification.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        print(json.dumps(report))
    finally:
        sql('DROP DATABASE '+schema+';')

if __name__=='__main__':main()
