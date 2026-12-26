"""Real browser regression against the isolated smoke MySQL/API; never writes to the business API.

Start scripts/smoke-stack.ps1 and the frontend dev server first. Run with Python + Playwright.
Screenshots and fixture credentials are stored only in the ignored .runtime directory.
"""
from pathlib import Path
from datetime import datetime, timezone, timedelta
import io
import json
import os
import re
import secrets
import subprocess
import time
import urllib.error
import urllib.request
import uuid
import zipfile
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parents[2]
AUDIT = ROOT / '.runtime/frontend-review'
API = 'http://127.0.0.1:18082'
UI = 'http://localhost:5173'

def api(path, method='GET', body=None, token=None, headers=None):
    h = {'Content-Type': 'application/json', **(headers or {})}
    if token:
        h['Authorization'] = 'Bearer ' + token
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode()
    try:
        with urllib.request.urlopen(urllib.request.Request(API + path, data=data, headers=h, method=method), timeout=30) as res:
            raw = res.read()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as exc:
        raise AssertionError(f'{method} {path}: {exc.code} {exc.read().decode()}') from exc

def upload(token, name, data, purpose='SUBMISSION'):
    boundary = 'obh-' + uuid.uuid4().hex
    body = (f'--{boundary}\r\nContent-Disposition: form-data; name="purpose"\r\n\r\n{purpose}\r\n'
            f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\nContent-Type: application/octet-stream\r\n\r\n').encode() + data + f'\r\n--{boundary}--\r\n'.encode()
    with urllib.request.urlopen(urllib.request.Request(API + '/api/v1/assets', data=body, method='POST', headers={'Authorization': 'Bearer ' + token, 'Content-Type': 'multipart/form-data; boundary=' + boundary}), timeout=30) as res:
        return json.load(res)

def fixtures():
    # Refuse mutations unless the target is the dedicated smoke container with the isolated database.
    info = json.loads(subprocess.check_output(['docker', 'inspect', 'openbenchhub-smoke-api'], text=True))[0]
    env = dict(x.split('=', 1) for x in info['Config']['Env'] if '=' in x)
    assert env['DB_URL'].split('?', 1)[0].endswith('/openbenchhub_test')
    assert info['Config']['Labels']['io.openbenchhub.purpose'] == 'smoke'
    saved = AUDIT / 'fixtures.json'
    if saved.exists():
        result = json.loads(saved.read_text(encoding='utf-8'))
        for role in ('author','reviewer','other','admin'):
            try: api('/api/v1/auth/me', token=result[role]['accessToken'])
            except AssertionError:
                old = result[role]
                result[role] = {**api('/api/v1/auth/login','POST',{'login':old['user']['login'],'password':old['password']}), 'password':old['password']}
        saved.write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
        return result
    config = dict(line.split('=', 1) for line in (ROOT / '.env').read_text(encoding='utf-8').splitlines() if line and not line.startswith('#') and '=' in line)
    admin = api('/api/v1/auth/login', 'POST', {'login': config['BOOTSTRAP_ADMIN_LOGIN'], 'password': config['BOOTSTRAP_ADMIN_PASSWORD']})
    admin['password'] = config['BOOTSTRAP_ADMIN_PASSWORD']
    suffix = uuid.uuid4().hex[:10]
    def user(role):
        password = secrets.token_hex(16)
        u = api('/api/v1/auth/register', 'POST', {'login': 'ui-' + role + '-' + suffix, 'password': password})
        u['password'] = password
        return u
    author, reviewer, other = user('author'), user('reviewer'), user('other')
    token = author['accessToken']
    resource = upload(token, 'material.txt', b'Fixture evidence: first period 100, second period 120.', 'RESOURCE')
    result = {'admin': admin, 'author': author, 'reviewer': reviewer, 'other': other, 'versions': {}, 'submissions': {}, 'tag': 'ui-' + suffix}
    modes = [('FRONTEND','HUMAN_PAIRWISE','STATIC_SITE'), ('BACKEND','HTTP_TESTS','FILES'), ('ALGORITHM','HIDDEN_TESTS','FILES'), ('MATH','NUMERIC_EXACT','TEXT'), ('WRITING','HUMAN_RUBRIC','TEXT'), ('RESEARCH','HUMAN_RUBRIC','TEXT'), ('PROOF','HUMAN_RUBRIC','TEXT'), ('STRUCTURED','MATH_STRUCTURED','TEXT'), ('EXTERNAL','HUMAN_PAIRWISE','TEXT')]
    run = {'model':'fixture-model','provider':'fixture','harness':'fixture','harnessVersion':'1','attempts':1,'humanEdited':False,'networkUsed':False,'durationSeconds':5,'totalTokens':100,'notes':'Browser regression fixture; not a model run'}
    def submit(v, text=None, asset=None, owner=author):
        body = {'manifestHash':v['manifestHash'], 'run':run}
        body.update({'textContent':text} if text is not None else {'assetId':asset['id']})
        created = api(f"/api/v1/versions/{v['id']}/submissions", 'POST', body, owner['accessToken'], {'Idempotency-Key':str(uuid.uuid4())})
        return api(f"/api/v1/submissions/{created['id']}/seal", 'POST', token=owner['accessToken'])
    for category, mode, output in modes:
        spec = {'title':'UI fixture ' + category, 'summary':'Isolated browser test fixture', 'category':'MATH' if category in ('PROOF','STRUCTURED') else 'WRITING' if category == 'EXTERNAL' else category, 'kind':'EXTERNAL_INDEX' if category == 'EXTERNAL' else 'HOSTED', 'prompt':'Explain the result with evidence.\n\n**Markdown** <strong>Raw HTML must stay text</strong>', 'license':'CC0-1.0', 'attribution':'Synthetic test fixture', 'sourceUrl':'https://example.org/fixture' if category == 'EXTERNAL' else None, 'sourceRevision':None, 'tags':[result['tag'],category.lower()], 'resourceIds':[resource['id']] if category == 'RESEARCH' else [], 'output':{'kind':output, 'requiredFiles':['index.html'] if output == 'STATIC_SITE' else ['main.py'] if output == 'FILES' else []}, 'permissions':{'network':False,'browser':False,'shell':False,'networkAllowList':[]}, 'limits':{'maxAttempts':1,'maxSeconds':300,'maxTokens':5000}, 'evaluation':{'mode':mode,'criteria':[{'id':'evidence','label':'Evidence','weight':100,'description':'Fixture evidence'}] if mode == 'HUMAN_RUBRIC' else [],'instructions':'Review fixture evidence.'}}
        v = api('/api/v1/benchmarks', 'POST', {'slug':'ui-' + category.lower() + '-' + suffix,'number':'1.0.0','spec':spec}, token)
        if mode == 'NUMERIC_EXACT':
            api(f"/api/v1/versions/{v['id']}/numeric-key", 'PUT', {'expected':'42','absoluteTolerance':'0','relativeTolerance':'0'}, token)
        if mode in ('HTTP_TESTS','HIDDEN_TESTS','MATH_STRUCTURED'):
            config = {'kind':mode,'runtime':'PYTHON_312_V1','timeoutSeconds':1,'memoryMiB':64,'cases':[],'questions':[]}
            if mode == 'MATH_STRUCTURED':
                config['questions'] = [{'id':'fraction','type':'RATIONAL','expected':'1/2','unit':'','absoluteTolerance':'0','relativeTolerance':'0','weight':1}]
                config.pop('runtime')
            elif mode == 'HTTP_TESTS':
                config['cases'] = [{'input':'','expected':'ok','path':'/status','method':'GET','statusCode':200}]
            else:
                config['cases'] = [{'input':'1\n','expected':'1\n'}]
            api(f"/api/v1/versions/{v['id']}/grader", 'PUT', config, token)
        api(f"/api/v1/versions/{v['id']}/request-review", 'POST', token=token)
        v = api(f"/api/v1/admin/versions/{v['id']}/review", 'POST', {'approve':True,'note':'Isolated UI fixture'}, admin['accessToken'])
        result['versions'][category] = v
        if category == 'EXTERNAL':
            continue
        text = {'MATH':'42','STRUCTURED':'{"fraction":{"answer":"1/2","unit":""}}','PROOF':'## Proof\n\nLet $x=2$. Then $x^2=4$.\n\nThe conclusion follows.','WRITING':'## Fixture story\n\nA short story.','RESEARCH':'## Fixture report\n\nThe material supports an increase.'}.get(category)
        asset = None
        if output != 'TEXT':
            data = io.BytesIO()
            with zipfile.ZipFile(data,'w') as z:
                z.writestr('index.html' if output == 'STATIC_SITE' else 'main.py', '<!doctype html><title>Fixture</title><h1>Fixture preview</h1><button onclick="this.textContent=\'Clicked\'">Try fixture</button>' if output == 'STATIC_SITE' else 'print(1)')
            asset = upload(token,'fixture.zip',data.getvalue())
        s = submit(v,text,asset)
        result['submissions'][category] = s
        if category == 'FRONTEND':
            asset2 = upload(other['accessToken'],'fixture.html',b'<!doctype html><h1>Other fixture</h1>')
            submit(v,asset=asset2,owner=other)
        if category == 'WRITING':
            for i in range(20):
                submit(v, f'Pagination fixture {i}')
        if category == 'RESEARCH':
            api(f"/api/v1/submissions/{s['id']}/evidence",'POST',{'track':'FIXED_MATERIAL','sources':[{'id':'source1','title':'Fixture material','resourceId':resource['id'],'quotation':'First 100, second 120.'}],'claims':[{'id':'claim1','statement':'Increase','sourceIds':['source1'],'reasoning':'120 exceeds 100.'}]},token)
            for who in (reviewer, other):
                api('/api/v1/admin/review-assignments','POST',{'submissionId':s['id'],'reviewerId':who['user']['id'],'dueAt':(datetime.now(timezone.utc)+timedelta(days=1)).isoformat()},admin['accessToken'])
            rating={'status':'COMPLETED','ratings':{'evidence':{'score':70,'evidence':'Other reviewer fixture'}},'note':'Other reviewer first'}
            api(f"/api/v1/submissions/{s['id']}/reviews",'POST',rating,other['accessToken'])
    saved.write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
    return result

def main():
    AUDIT.mkdir(parents=True,exist_ok=True)
    for _ in range(60):
        try:
            with urllib.request.urlopen(API + '/actuator/health', timeout=2) as response:
                if json.load(response)['status'] == 'UP': break
        except (OSError, urllib.error.URLError): time.sleep(1)
    else: raise RuntimeError('Isolated API is not ready')
    f = fixtures()
    checks = []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        context = browser.new_context(viewport={'width':1440,'height':1000})
        page = context.new_page()
        errors = []
        page.on('pageerror',lambda e: errors.append(str(e)))
        def proxy(route):
            # Actual HTTP responses from the isolated API, not fabricated UI results.
            response = route.fetch(url=API + route.request.url.split('/api/v1',1)[0].replace(UI,'') + '/api/v1' + route.request.url.split('/api/v1',1)[1])
            route.fulfill(response=response)
        context.route('**/api/v1/**',proxy)
        page.goto(UI)
        expect(page.locator('.cat-card').first).to_be_visible()
        def go(path):
            page.evaluate('(path) => document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)',path)
            page.wait_for_timeout(150)
        def login(who):
            go('/login')
            page.get_by_label('账户名',exact=True).fill(who['user']['login'])
            page.get_by_label('密码',exact=True).fill(who['password'])
            page.get_by_role('button',name='登录',exact=True).click()
            expect(page).to_have_url(UI + '/me')
        for category,v in f['versions'].items():
            go('/b/' + v['slug'])
            expect(page.locator('.certificate')).to_be_visible()
            expect(page.get_by_text(v['spec']['title'],exact=True).first).to_be_visible()
            if category == 'EXTERNAL':
                expect(page.get_by_role('link',name='前往原站')).to_have_attribute('href','https://example.org/fixture')
                expect(page.get_by_role('button',name='提交作品',exact=True)).to_have_count(0)
            if category == 'WRITING':
                expect(page.get_by_role('button',name='下一页 →',exact=True)).to_be_visible()
                expect(page.get_by_role('button',name='← 上一页',exact=True)).to_be_disabled()
                page.get_by_role('button',name='下一页 →',exact=True).click()
                expect(page.locator('.ledger-table tbody tr').first).to_be_visible()
                expect(page.locator('.pager')).to_contain_text('第 2 页')
                expect(page.locator('.ledger-table:visible tbody tr')).to_have_count(1)
        checks.append('Published detail pages, external-source link, and 21-item submission pagination')
        go('/?tag=' + f['tag'] + '&kind=EXTERNAL_INDEX')
        expect(page.locator('.cat-card')).to_have_count(1)
        expect(page.locator('.cat-card')).to_contain_text('EXTERNAL')
        page.locator('.cat-card').focus()
        page.keyboard.press('Enter')
        expect(page.locator('.certificate')).to_be_visible()
        checks.append('Combined server-side kind/tag filtering and keyboard card navigation')
        for category,s in f['submissions'].items():
            go('/submissions/' + s['id'])
            expect(page.locator('.certificate')).to_be_visible()
            if category == 'PROOF':
                expect(page.locator('.markdown h2')).to_have_text('Proof')
                expect(page.locator('.katex')).to_have_count(2)
                expect(page.get_by_text('标量作答（NUMERIC_EXACT）：',exact=True)).to_have_count(0)
            if category == 'FRONTEND':
                frame = page.locator('iframe')
                expect(frame).to_have_attribute('sandbox','allow-scripts')
                page.frame_locator('iframe').get_by_role('button',name='Try fixture').click()
                expect(page.frame_locator('iframe').get_by_role('button',name='Clicked')).to_be_visible()
            if category in ('BACKEND','ALGORITHM'):
                expect(page.get_by_text('尚无执行结果（任务可能仍在队列中）。',exact=True)).to_be_visible()
        checks.append('All six result domains, structured math, proof prose/formulas and isolated interactive preview')
        # Compare flow: multi-select on the submissions tab -> /versions/:id/compare.
        v=f['versions']['WRITING']
        go('/b/' + v['slug'])
        boxes=page.locator('.ledger-table input[type=checkbox]')
        expect(boxes.first).to_be_visible()
        boxes.nth(0).check()
        boxes.nth(1).check()
        expect(page.locator('.compare-bar')).to_contain_text('已选 2 份作品')
        page.get_by_role('button',name='对比所选',exact=True).click()
        expect(page).to_have_url(re.compile(re.escape('/versions/' + v['id'] + '/compare') + r'\?ids=[^&]+,[^&]+$'))
        cols=page.locator('.compare-grid .compare-col')
        expect(cols).to_have_count(2)
        expect(cols.nth(0)).to_contain_text('fixture-model')
        expect(cols.nth(1)).to_contain_text('fixture-model')
        expect(page.locator('.compare-grid')).to_contain_text('Pagination fixture')
        expect(page.get_by_text('同步滚动',exact=True)).to_be_visible()
        checks.append('Submissions-tab multi-select lands on /versions/:id/compare with two populated columns and the sync-scroll toggle')
        # A single/invalid id shows the guidance plate instead of a broken grid.
        go('/versions/' + v['id'] + '/compare?ids=' + f['submissions']['WRITING']['id'])
        expect(page.locator('.empty-plate')).to_contain_text('如何开始对比')
        expect(page.get_by_role('link',name='回到基准',exact=True)).to_be_visible()
        checks.append('Compare view with a single id shows the guidance empty plate with a way back to the benchmark')
        # Rendering-only robustness tests, explicitly separated from real API fixtures.
        rendered=page.evaluate('async () => (await import("/src/lib/markdown.ts")).renderMarkdown("<strong>raw</strong> [bad](javascript:alert(1)) **good**")')
        assert '&lt;strong&gt;raw&lt;/strong&gt;' in rendered and 'href="javascript:' not in rendered and '<strong>good</strong>' in rendered
        checks.append('Raw HTML remains text, unsafe links removed, normal Markdown preserved')
        math_source = r'''正文 $x_1 + x_2$，括号 \(y_1 + y_2\)。

\[z_1 + z_2\]

$$w_1 + w_2$$

`$code_1 + code_2$` and [plain $link$](https://example.org)

```tex
\(code_1 + code_2\)
```

<img src=x onerror=alert(1)> $\href{javascript:alert(1)}{x}$
'''
        math_result = page.evaluate('''async (source) => {
          const html = (await import('/src/lib/math-markdown.ts')).renderMathMarkdown(source);
          const doc = new DOMParser().parseFromString(html, 'text/html');
          return {expressions: [...doc.querySelectorAll('annotation[encoding="application/x-tex"]')].map(x=>x.textContent), code: [...doc.querySelectorAll('code')].map(x=>x.textContent), link: doc.querySelector('a')?.textContent, leakedMarker: html.includes('OBHMATH'), unsafe: !!doc.querySelector('img,script,[onerror],a[href^="javascript:"]')};
        }''', math_source)
        assert math_result['expressions'][:4] == ['x_1 + x_2','y_1 + y_2','z_1 + z_2','w_1 + w_2'], math_result
        assert math_result['code'] == ['$code_1 + code_2$', '\\(code_1 + code_2\\)\n'], math_result
        assert math_result['link'] == 'plain $link$' and not math_result['leakedMarker'] and not math_result['unsafe'], math_result
        checks.append('Math delimiters and subscripts survive Markdown; code, links and untrusted TeX stay safe')
        login(f['author'])
        go('/admin')
        expect(page).to_have_url(UI + '/403')
        checks.append('Ordinary account cannot enter admin routes')
        v=f['versions']['MATH']
        go('/versions/' + v['id'] + '/submit')
        expect(page.locator('fieldset')).to_be_visible()
        page.locator('textarea').first.fill('42')
        for placeholder,value in [('如 qwen3-32b','fixture-model'),('如 aliyun / 自托管','fixture'),('如 manual-copy / 自研 harness','fixture'),('如 1.0.0','1')]:
            page.get_by_placeholder(placeholder,exact=True).fill(value)
        page.locator('input[type=number]').nth(1).fill('5')
        page.locator('input[type=number]').nth(2).fill('100')
        request_records=[]
        def lose_first_response(route):
            request_records.append((route.request.headers.get('idempotency-key'), route.request.post_data))
            response=route.fetch(url=API + '/api/v1/versions/' + v['id'] + '/submissions')
            if len(request_records)==1: route.abort('failed')
            else: route.fulfill(response=response)
        pattern='**/api/v1/versions/' + v['id'] + '/submissions'
        page.route(pattern,lose_first_response)
        page.get_by_role('button',name='提交作品',exact=True).click()
        expect(page.get_by_role('button',name='重试原提交')).to_be_visible()
        expect(page.locator('fieldset textarea').first).to_be_disabled()
        page.get_by_role('button',name='重试原提交').click()
        expect(page.get_by_role('button',name='发布作品（公开后不可修改）')).to_be_visible()
        assert len(request_records)==2 and request_records[0]==request_records[1]
        page.unroute(pattern,lose_first_response)
        page.get_by_role('button',name='发布作品（公开后不可修改）').click()
        dialog=page.get_by_role('dialog',name='确认发布')
        expect(dialog).to_be_visible()
        dialog.get_by_role('button',name='确认发布',exact=True).click()
        expect(page.get_by_role('button',name='查看详情',exact=True)).to_be_visible()
        checks.append('Lost submission response reuses identical body/key, then seals successfully')
        # 200 + empty response is the actual logout-all controller contract.
        go('/me')
        page.get_by_role('button',name='退出所有设备',exact=True).click()
        page.get_by_role('dialog',name='退出所有设备').get_by_role('button',name='确认退出',exact=True).click()
        expect(page).to_have_url(re.compile('/login'))
        checks.append('Successful empty-body logout-all clears session without JSON errors')
        login(f['reviewer'])
        go('/me/review-assignments')
        enter=page.get_by_role('button',name=re.compile('^(进入评审|修正评分)$'))
        expect(enter).to_be_visible()
        enter.click()
        expect(page.get_by_label('核查依据（必填）')).to_be_visible()
        page.get_by_label('核查依据（必填）').fill('Browser fixture: source supports an increase, not profitability.')
        page.get_by_label('核查结论').select_option('SUPPORTED')
        prior_checks=len(api('/api/v1/submissions/'+f['submissions']['RESEARCH']['id']+'/evidence')['checks'])
        with page.expect_response(lambda response: response.request.method == 'POST' and response.url.endswith('/citation-checks')) as saved_check:
            page.get_by_role('button',name=re.compile('^提交(引用核查|核查修正)$')).click()
        assert saved_check.value.ok
        expect(page.get_by_role('button',name='提交核查修正',exact=True)).to_be_visible()
        expect(page.get_by_role('button',name='提交核查修正',exact=True)).to_be_enabled()
        page.get_by_label('核查结论').select_option('UNVERIFIABLE')
        with page.expect_response(lambda response: response.request.method == 'POST' and response.url.endswith('/citation-checks')) as corrected_check:
            page.get_by_role('button',name='提交核查修正',exact=True).click()
        assert corrected_check.value.ok
        expect(page.get_by_role('button',name='提交核查修正',exact=True)).to_be_enabled()
        form=page.locator('.form-block').filter(has=page.get_by_role('heading',name=re.compile('^(人工评分|修正评分)$')))
        form.locator('input[type=number]').fill('81')
        form.locator('textarea').nth(0).fill('Reviewer own fixture evidence')
        form.locator('textarea').nth(1).fill('Own first review')
        with page.expect_response(lambda response: response.request.method == 'POST' and response.url.endswith(('/reviews','/corrections'))) as saved_review:
            form.get_by_role('button',name=re.compile('^提交评分(修正)?$')).click()
        assert saved_review.value.ok
        expect(page.get_by_role('heading',name='修正评分',exact=True)).to_be_visible()
        form=page.locator('.form-block').filter(has=page.get_by_role('heading',name='修正评分',exact=True))
        expect(form.get_by_role('button',name='提交评分修正',exact=True)).to_be_enabled()
        expect(form.locator('input[type=number]')).to_have_value('81')
        form.locator('input[type=number]').fill('82')
        with page.expect_response(lambda response: response.request.method == 'POST' and response.url.endswith('/corrections')) as corrected_review:
            form.get_by_role('button',name='提交评分修正',exact=True).click()
        assert corrected_review.value.ok
        expect(form.get_by_role('button',name='提交评分修正',exact=True)).to_be_enabled()
        evaluation=api('/api/v1/submissions/'+f['submissions']['RESEARCH']['id']+'/evaluations',token=f['reviewer']['accessToken'])
        mine=[e for e in evaluation if e['current'] and e['authoredByMe']]
        assert len(mine)==1 and mine[0]['score']==82
        assert any(e['score']==70 and e['current'] and not e['authoredByMe'] for e in evaluation)
        evidence=api('/api/v1/submissions/'+f['submissions']['RESEARCH']['id']+'/evidence')
        assert len(evidence['checks'])==prior_checks+2 and sum(c['current'] for c in evidence['checks'])==1
        checks.append('Research citation review/correction and reviewer-owned rubric correction preserve other reviewers and history')
        login(f['admin'])
        for path in ['','/reviews','/collections','/reports','/users','/review-assignments','/models','/harnesses','/suites','/workers','/controlled-runs','/audit']:
            go('/admin' + path)
            expect(page.locator('main')).to_be_visible()
            page.wait_for_timeout(150)
        checks.append('Admin route sweep against actual isolated API')
        page.set_viewport_size({'width':390,'height':844})
        go('/submissions/' + f['submissions']['RESEARCH']['id'])
        expect(page.locator('.certificate')).to_be_visible()
        page.screenshot(path=str(AUDIT/'research-mobile.png'),full_page=True)
        assert page.evaluate('document.documentElement.scrollWidth') <= 390
        checks.append('390px research detail has no page-level horizontal overflow')
        assert not errors, errors
        browser.close()
    (AUDIT/'browser-verification.json').write_text(json.dumps({'passed':True,'checks':checks,'pageErrors':errors,'api':'isolated smoke API / openbenchhub_test','externalModelCalls':0},ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps({'passed':True,'checks':checks},ensure_ascii=False,indent=2))

if __name__=='__main__':
    main()
