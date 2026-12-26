"""Headless real browser verification; local synthetic fixtures only, no Computer Use."""
import json
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

ROOT=Path(__file__).resolve().parent.parent
WORK=ROOT/'.runtime/multimodal-check';SHOTS=WORK/'previews';SHOTS.mkdir(exist_ok=True)
WEB='http://127.0.0.1:5178'

def main():
    fixtures=json.loads((WORK/'fixtures.json').read_text(encoding='utf-8'));accounts=json.loads((WORK/'accounts.json').read_text(encoding='utf-8'));errors=[];report=[]
    with sync_playwright() as p:
        browser=p.chromium.launch()
        context=browser.new_context(viewport={'width':1280,'height':960})
        page=context.new_page();page.on('pageerror',lambda e:errors.append(str(e)))
        def login(role):
            user=accounts[role]
            r=context.request.post(WEB+'/api/v1/auth/browser/login',data={'login':user['login'],'password':user['password']},headers={'Origin':WEB,'X-OBH-Browser':'1'})
            assert r.status==200,r.text()
        def shot(name,path,width=1280):
            page.set_viewport_size({'width':width,'height':960 if width>600 else 844});page.goto(WEB+path);page.wait_for_load_state('networkidle');page.evaluate('document.fonts.ready')
            if name=='benchmark-images':page.get_by_role('button',name='题目说明',exact=True).click()
            assert page.evaluate('document.documentElement.scrollWidth<=innerWidth+1'),('page overflow',name,width)
            for image in page.locator('.image-stage img:visible').all():expect(image).to_be_visible();assert image.evaluate('(i)=>i.complete&&i.naturalWidth>0'),('broken image',name)
            page.screenshot(path=str(SHOTS/(name+f'-{width}.png')),full_page=True);report.append({'page':name,'width':width,'overflow':False})
        for width in [1280,390,320]:
            shot('editing-detail','/submissions/'+fixtures['edited']['id'],width)
            if width==1280:
                page.locator('button.tool-expand').first.click()
                expect(page.get_by_role('button',name='退出全屏',exact=True)).to_be_visible()
                page.screenshot(path=str(SHOTS/'image-fullscreen-1280.png'))
                page.get_by_role('button',name='退出全屏',exact=True).click()
        understanding=fixtures['understanding'];editing=fixtures['editing']
        shot('benchmark-images',f"/b/{understanding['slug']}/v/{understanding['number']}?tab=prompt")
        login('runner');shot('understanding-submit','/versions/'+understanding['id']+'/submit',390)
        expect(page.get_by_text('已填写 0 / 3 题。',exact=False)).to_be_visible()
        page.locator('textarea#case-0001').fill('red');expect(page.get_by_text('已填写 1 / 3 题。',exact=False)).to_be_visible()
        login('voter');shot('anonymous-images','/versions/'+editing['id']+'/pairs',1280)
        expect(page.locator('.image-stage img').first).to_be_visible()
        anonymous=page.locator('.image-gallery');assert anonymous.count()>=2
        assert not page.get_by_role('link',name='查看原图').count()
        assert 'Synthetic Validation Model' not in page.locator('main').inner_text()
        page.locator('button.tool-expand').first.click();expect(page.get_by_role('button',name='退出全屏',exact=True)).to_be_visible()
        page.get_by_role('button',name='退出全屏',exact=True).click()
        shot('anonymous-images','/versions/'+editing['id']+'/pairs',390)
        login('author');shot('create-multimodal','/new/benchmark',390)
        page.locator('#spec-title').fill('Browser synthetic test');page.locator('#spec-category').select_option('MULTIMODAL')
        page.locator('#vision-task').select_option('IMAGE_GENERATION');expect(page.locator('#spec-output-kind')).to_have_value('IMAGE_SET')
        page.locator('#vision-task').select_option('IMAGE_UNDERSTANDING');expect(page.locator('#spec-output-kind')).to_have_value('TEXT')
        # Real browser upload and success attachment, without publishing a new benchmark.
        page.locator('.image-upload input[type=file]').first.set_input_files(str(WORK/'small/fixture-1.png'))
        page.get_by_role('button',name='上传图片集',exact=True).click()
        expect(page.get_by_text('1 张图片已就绪。',exact=True)).to_be_visible(timeout=90000)
        page.screenshot(path=str(SHOTS/'create-image-upload-390.png')),report.append({'browserUpload':True})
        page.reload();page.wait_for_load_state('networkidle')
        # Private answer edits survive tab changes; a successful save updates the revision.
        body={'spec':{'title':'Private image answers browser fixture','category':'MULTIMODAL','prompt':'Name the color','vision':{'task':'IMAGE_UNDERSTANDING','datasetMode':'PER_IMAGE'},'resourceIds':understanding['spec']['resourceIds'],'evaluation':{'mode':'IMAGE_ANSWERS'}}}
        response=context.request.post(WEB+'/api/v1/benchmarks',data=body,headers={'Origin':WEB,'X-OBH-Browser':'1','Idempotency-Key':__import__('uuid').uuid4().hex})
        assert response.status==201,response.text();draft=response.json()
        page.goto(WEB+'/versions/'+draft['id']+'/edit');page.wait_for_load_state('networkidle')
        page.get_by_role('button',name='评测配置 · 图片标准答案判分',exact=True).click()
        for index,color in enumerate(['red','blue','green']):page.locator(f'#key-case-{index+1:04}').fill(color)
        page.get_by_role('button',name='任务定义',exact=True).click();page.get_by_role('button',name='评测配置 · 图片标准答案判分',exact=True).click()
        expect(page.locator('#key-case-0001')).to_have_value('red')
        page.get_by_role('button',name='保存私有标准答案',exact=True).click()
        expect(page.get_by_text('标准答案已保存，仅作者和管理员可见，可以提交审核。',exact=True)).to_be_visible()
        expect(page.get_by_role('button',name='提交审核',exact=True)).to_be_enabled()
        page.screenshot(path=str(SHOTS/'private-answer-editor-390.png'));report.append({'privateAnswerTabPersistence':True,'privateAnswerSave':True})
        assert not errors,errors
        browser.close()
    (WORK/'browser-verification.json').write_text(json.dumps({'checks':report,'pageErrors':errors,'headless':True,'syntheticOnly':True},ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps({'checks':len(report),'pageErrors':errors,'previews':str(SHOTS)}))

if __name__=='__main__':main()
